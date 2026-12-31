/*******************************************************************************
 * Copyright 2015 Defense Health Agency (DHA)
 *
 * If your use of this software does not include any GPLv2 components:
 * 	Licensed under the Apache License, Version 2.0 (the "License");
 * 	you may not use this file except in compliance with the License.
 * 	You may obtain a copy of the License at
 *
 * 	  http://www.apache.org/licenses/LICENSE-2.0
 *
 * 	Unless required by applicable law or agreed to in writing, software
 * 	distributed under the License is distributed on an "AS IS" BASIS,
 * 	WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * 	See the License for the specific language governing permissions and
 * 	limitations under the License.
 * ----------------------------------------------------------------------------
 * If your use of this software includes any GPLv2 components:
 * 	This program is free software; you can redistribute it and/or
 * 	modify it under the terms of the GNU General Public License
 * 	as published by the Free Software Foundation; either version 2
 * 	of the License, or (at your option) any later version.
 *
 * 	This program is distributed in the hope that it will be useful,
 * 	but WITHOUT ANY WARRANTY; without even the implied warranty of
 * 	MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * 	GNU General Public License for more details.
 *******************************************************************************/
package prerna.websocket;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.json.JSONObject;

import jakarta.websocket.CloseReason;
import jakarta.websocket.CloseReason.CloseCodes;
import jakarta.websocket.EndpointConfig;
import jakarta.websocket.OnClose;
import jakarta.websocket.OnError;
import jakarta.websocket.OnMessage;
import jakarta.websocket.OnOpen;
import jakarta.websocket.Session;
import jakarta.websocket.server.ServerEndpoint;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.StreamingOutput;
import prerna.auth.AccessPermissionEnum;
import prerna.auth.User;
import prerna.auth.utils.SecurityProjectUtils;
import prerna.logging.AppLogManager;
import prerna.engine.impl.model.RoomUtils;
import prerna.om.Insight;
import prerna.om.InsightStore;
import prerna.om.ThreadStore;
import prerna.reactor.agent.ClaudeCodeTranscriptParser;
import prerna.sablecc2.PixelRunner;
import prerna.sablecc2.PixelStreamUtility;
import prerna.util.Constants;

@ServerEndpoint(value = "/insightSocket", configurator = WSConfigurator.class)
public class InsightWebsocket {

	private static final Logger classLogger = LogManager.getLogger(InsightWebsocket.class);
	private static final String INSIGHT_ID = "INSIGHT_ID";

	/**
	 * Binds a socket to an insight of the HTTP session that opened it. The insight
	 * must already belong to that session, or be {@code new}, which opens a fresh
	 * insight for the session. Any other socket is closed, so one user can never
	 * run pixels in, or receive the output of, another session's insight.
	 *
	 * @param session the socket
	 * @param config  the handshake properties {@link WSConfigurator} set
	 */
	@OnOpen
	public void onOpen(Session session, EndpointConfig config) {
		classLogger.info("Creating new socket session");
		User user = (User) config.getUserProperties().get(Constants.SESSION_USER);
		String httpSessionId = (String) config.getUserProperties().get(WSConfigurator.HTTP_SESSION_ID);
		if (user == null || user.getLogins().isEmpty() || httpSessionId == null) {
			refuse(session, "User session is invalid");
			return;
		}

		Map<String, List<String>> params = session.getRequestParameterMap();
		List<String> id = params.get("insightId");
		String insightId = id == null || id.isEmpty() || id.get(0) == null ? "" : id.get(0).trim();
		if (insightId.isEmpty()) {
			refuse(session, "Must pass in insightId");
			return;
		}
		if (insightId.equalsIgnoreCase("new")) {
			// the new insight is the user's, so its id works on every endpoint the
			// user calls
			Insight in = new Insight();
			in.setUser(user);
			InsightStore.getInstance().put(in);
			InsightStore.getInstance().addToSessionHash(httpSessionId, in.getInsightId());
			insightId = in.getInsightId();
		} else {
			Set<String> sessionInsights = InsightStore.getInstance().getInsightIDsForSession(httpSessionId);
			if (sessionInsights == null || !sessionInsights.contains(insightId)
					|| InsightStore.getInstance().get(insightId) == null) {
				refuse(session, "Insight does not exist or does not belong to this session");
				return;
			}
		}
		session.getUserProperties().put(Constants.SESSION_USER, user);
		session.getUserProperties().put(INSIGHT_ID, insightId);
		session.getUserProperties().put(WSConfigurator.HTTP_SESSION_ID, httpSessionId);

		SocketSessionHandlerFactory.getHandler(insightId).addSession(session);
	}

	@OnClose
	public void close(Session session) {
		classLogger.info("Closing socket session");
		String insightId = (String) session.getUserProperties().get(INSIGHT_ID);
		if (insightId != null) {
			SocketSessionHandlerFactory.getHandler(insightId).removeSession(session);
		}
	}

	private static void refuse(Session session, String reason) {
		classLogger.warn("Refusing insight socket {}: {}", session.getId(), reason);
		try {
			session.close(new CloseReason(CloseCodes.VIOLATED_POLICY, reason));
		} catch (IOException e) {
			classLogger.error("Failed to close refused insight socket {}", session.getId(), e);
		}
	}

	@OnError
	public void onError(Session session, Throwable error) {
		classLogger.error("WebSocket error for session {}", session.getId(), error);
	}

	/**
	 * Handles one message on the socket. The container's thread carries only this
	 * socket's user, HTTP session and insight while the message runs, and nothing
	 * from what it served before or after.
	 *
	 * @param message the message, as JSON
	 * @param session the socket
	 */
	@OnMessage
	public void handleMessage(String message, Session session) {
		if (session.getUserProperties().get(INSIGHT_ID) == null) {
			sendError(session, "Socket is not bound to an insight");
			return;
		}
		ThreadStore.remove();
		try {
			ThreadStore.setUser((User) session.getUserProperties().get(Constants.SESSION_USER));
			ThreadStore.setSessionId((String) session.getUserProperties().get(WSConfigurator.HTTP_SESSION_ID));
			ThreadStore.setInsightId((String) session.getUserProperties().get(INSIGHT_ID));
			JSONObject json = new JSONObject(message);
			String action = json.optString("action", "pixel");

			switch (action) {
			case "watch":
				handleWatch(json, session);
				break;
			case "unwatch":
				handleUnwatch(json, session);
				break;
			case "pixel":
			default:
				handlePixel(json, session);
				break;
			}
		} finally {
			ThreadStore.remove();
		}
	}

	/**
	 * Start a streamer based on the "type" field in the message.
	 *
	 * Message format: { "action": "watch", "type": "claude_code", "roomId":
	 * "abc-123" }
	 */
	private void handleWatch(JSONObject json, Session session) {
		String insightId = (String) session.getUserProperties().get(INSIGHT_ID);
		String type = json.optString("type", "");
		String roomId = json.optString("roomId", "");
		String projectId = json.optString("projectId", "");

		if (type.isEmpty()) {
			sendError(session, "watch requires a 'type' field");
			return;
		}

		if (type.equals("claude_code")) {
			if (roomId.isEmpty()) {
				sendError(session, "watch of claude_code requires a 'roomId' field");
				return;
			}
			if (!canAccessRoom(session, roomId)) {
				sendError(session, "Room does not exist or you do not have access to it");
				return;
			}
		}

		// Project-scoped streams are gated here, before a streamer is ever created -
		// the socket only proves "logged in", not "allowed to see this project's logs".
		if ("app_logs".equals(type)) {
			if (!AppLogManager.isEnabled()) {
				sendError(session, "Application logging is disabled");
				return;
			}
			if (projectId.isEmpty()) {
				sendError(session, "app_logs watch requires a 'projectId' field");
				return;
			}
			User user = (User) session.getUserProperties().get(Constants.SESSION_USER);
			if (!isProjectOwner(user, projectId)) {
				sendError(session, "Only project owners can view app logs");
				return;
			}
		}

		FileStreamer streamer = createStreamer(type, json, insightId, session);
		if (streamer == null) {
			sendError(session, "Unknown streamer type: " + type);
			return;
		}

		// Key by whichever scope id the type uses - roomId for claude_code,
		// projectId for app_logs - so two different watches on the same insight
		// don't collide under an empty-string key.
		String streamerKey = buildStreamerKey(type, roomId, projectId, session);
		SocketSessionHandler handler = SocketSessionHandlerFactory.getHandler(insightId);
		handler.startStreamer(streamerKey, streamer, "app_logs".equals(type) ? session.getId() : null);

		// Acknowledge the watch start
		JSONObject ack = new JSONObject();
		ack.put("action", "watch_started");
		ack.put("type", type);
		if (!roomId.isEmpty()) {
			ack.put("roomId", roomId);
		}
		if (!projectId.isEmpty()) {
			ack.put("projectId", projectId);
		}
		try {
			// Same lock SocketSessionHandler uses - a streamer thread pushing a line to
			// this session and this ack send must not race Tomcat's WS RemoteEndpoint.
			synchronized (session) {
				session.getBasicRemote().sendText(ack.toString());
			}
		} catch (IOException e) {
			classLogger.error("Failed to send watch ack", e);
		}
	}

	/**
	 * Whether {@code user} is an owner of {@code projectId}. App logs can expose
	 * request/response payloads and other users' activity, so this stays
	 * owner-only, not owner-or-editor.
	 */
	private boolean isProjectOwner(User user, String projectId) {
		if (user == null || user.getPrimaryLoginToken() == null) {
			return false;
		}
		String userId = user.getPrimaryLoginToken().getId();
		Integer permissionLvl = SecurityProjectUtils.getUserProjectPermission(userId, projectId);
		return permissionLvl != null && AccessPermissionEnum.isOwner(permissionLvl);
	}

	/**
	 * Create the appropriate FileStreamer for the given type. Add new streamer
	 * types here as simple cases.
	 */
	private FileStreamer createStreamer(String type, JSONObject json, String insightId, Session session) {
		switch (type) {
		case "claude_code": {
			String roomId = json.getString("roomId");
			return new ClaudeCodeHistoryStreamer(roomId, insightId, ClaudeCodeTranscriptParser::parse);
		}
		case "app_logs": {
			String projectId = json.getString("projectId");
			String projectName = SecurityProjectUtils.getProjectAliasForId(projectId);
			User user = (User) session.getUserProperties().get(Constants.SESSION_USER);
			return new AppLogStreamer(projectId, projectName, insightId, session.getId(),
					user.getPrimaryLoginToken().getId(),
					(String) session.getUserProperties().get(WSConfigurator.HTTP_SESSION_ID));
		}
		default:
			return null;
		}
	}

	/**
	 * Checks that the socket's user may read a room, the same way the room's pixels
	 * do, before its transcript is streamed.
	 *
	 * @param session the socket
	 * @param roomId  the room to watch
	 * @return {@code true} when the room exists and belongs to the user
	 */
	private static boolean canAccessRoom(Session session, String roomId) {
		User user = (User) session.getUserProperties().get(Constants.SESSION_USER);
		Insight in = InsightStore.getInstance().get((String) session.getUserProperties().get(INSIGHT_ID));
		if (user == null || in == null) {
			return false;
		}
		in.setUser(user);
		try {
			RoomUtils.getOrLoadRoom(roomId, in);
			return true;
		} catch (RuntimeException e) {
			classLogger.warn("Refusing to stream room {} to socket {}", roomId, session.getId(), e);
			return false;
		}
	}

	/**
	 * Stop a streamer by type and roomId/projectId.
	 *
	 * Message format: { "action": "unwatch", "type": "claude_code", "roomId":
	 * "abc-123" }
	 */
	private void handleUnwatch(JSONObject json, Session session) {
		String insightId = (String) session.getUserProperties().get(INSIGHT_ID);
		String type = json.optString("type", "");
		String roomId = json.optString("roomId", "");
		String projectId = json.optString("projectId", "");
		String streamerKey = buildStreamerKey(type, roomId, projectId, session);

		SocketSessionHandler handler = SocketSessionHandlerFactory.getHandler(insightId);
		handler.stopStreamer(streamerKey);
	}

	private String buildStreamerKey(String type, String roomId, String projectId, Session session) {
		String scopeId = roomId.isEmpty() ? projectId : roomId;
		if ("app_logs".equals(type)) {
			return type + ":" + scopeId + ":" + session.getId();
		}
		return type + ":" + scopeId;
	}

	/**
	 * Run a pixel expression (original behavior).
	 *
	 * Message format: { "action": "pixel", (optional - this is the default)
	 * "insightId": "...", "pixel": "GetSystemConfig();" }
	 */
	private void handlePixel(JSONObject json, Session session) {
		User user = (User) session.getUserProperties().get(Constants.SESSION_USER);
		String insightId = (String) session.getUserProperties().get(INSIGHT_ID);

		String pixelString = json.optString("pixel", "").trim();
		if (pixelString.isEmpty()) {
			sendError(session, "pixel requires a 'pixel' field");
			return;
		}
		if (!pixelString.endsWith(";")) {
			pixelString = pixelString + ";";
		}

		Insight in = InsightStore.getInstance().get(insightId);
		if (in == null) {
			sendError(session, "Insight " + insightId + " no longer exists");
			return;
		}
		// set the user
		in.setUser(user);

		PixelRunner runner = in.runPixel(pixelString);
		StreamingOutput streamingOutput = PixelStreamUtility.collectPixelData(runner, null);
		final ByteArrayOutputStream baos = new ByteArrayOutputStream();
		try {
			streamingOutput.write(baos);
		} catch (WebApplicationException e) {
			classLogger.error("Failed to write the pixel stream output for insight {}", insightId, e);
		} catch (IOException e) {
			classLogger.error("Failed to write the pixel stream output for insight {}", insightId, e);
		}
		String returnData = new String(baos.toByteArray());
		SocketSessionHandler handler = SocketSessionHandlerFactory.getHandler(insightId);
		handler.updateRecipe(returnData);
	}

	private void sendError(Session session, String errorMessage) {
		try {
			JSONObject error = new JSONObject();
			error.put("action", "error");
			error.put("message", errorMessage);
			synchronized (session) {
				session.getBasicRemote().sendText(error.toString());
			}
		} catch (IOException e) {
			classLogger.error("Failed to send error to client", e);
		}
	}
}
