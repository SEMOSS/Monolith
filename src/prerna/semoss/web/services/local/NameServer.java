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
package prerna.semoss.web.services.local;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URLEncoder;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.apache.commons.io.FilenameUtils;
import org.apache.http.HttpEntity;
import org.apache.http.client.ClientProtocolException;
import org.apache.http.client.methods.CloseableHttpResponse;
import org.apache.http.client.methods.HttpGet;
import org.apache.http.impl.client.CloseableHttpClient;
import org.apache.http.impl.client.HttpClients;
import org.apache.http.util.EntityUtils;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.json.JSONObject;
import org.jsoup.Jsoup;

import com.github.f4b6a3.uuid.alt.GUID;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonSyntaxException;
import com.google.gson.ToNumberPolicy;
import com.google.gson.internal.LinkedTreeMap;

import jakarta.annotation.security.PermitAll;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.MultivaluedMap;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.StreamingOutput;
import prerna.auth.User;
import prerna.auth.utils.SecurityEngineUtils;
import prerna.auth.utils.SecurityInsightUtils;
import prerna.engine.api.IDatabaseEngine;
import prerna.om.Insight;
import prerna.om.InsightStore;
import prerna.om.ThreadStore;
import prerna.reactor.IReactor;
import prerna.reactor.ReactorFactory;
import prerna.reactor.agent.AgentCancelHook;
import prerna.reactor.agent.mcp.MCPErrorCode;
import prerna.reactor.agent.mcp.MCPUtility;
import prerna.reactor.agent.run.AgentRunService;
import prerna.reactor.agent.stream.AgentRunStreamService;
import prerna.sablecc2.PixelRunner;
import prerna.sablecc2.PixelStreamUtility;
import prerna.sablecc2.PixelUtility;
import prerna.sablecc2.comm.JobStreamEnvelopes;
import prerna.sablecc2.comm.PixelJobManager;
import prerna.sablecc2.comm.PixelJobManager.InterruptResult;
import prerna.sablecc2.comm.PixelJobRunner;
import prerna.sablecc2.comm.PixelJobStatus;
import prerna.sablecc2.om.execptions.SemossMCPException;
import prerna.security.SecretRedactor;
import prerna.tcp.client.SocketClient;
import prerna.util.ChromeDriverUtility;
import prerna.util.Constants;
import prerna.util.Utility;
import prerna.util.gson.GsonUtility;
import prerna.web.services.util.WebUtility;

/**
 * Serves the {@code /engine} endpoints. Most of them run pixel for the signed
 * in user: {@code /runPixel}, {@code /runPython} and {@code /runReactorMCP}
 * answer with the output of the run, and {@code /runPixelAsync} starts a job
 * whose status, messages and result the job endpoints serve to the session that
 * started it. The class also sends files an insight exported, answers with an
 * insight's pipeline, and serves the engine and insight search endpoints.
 * <p>
 * An endpoint that takes an insight id serves only the caller's own open
 * insight ({@link ResourceUtility#getCallerInsight}), from any session, and
 * answers another person's insight as one that is not open.
 */
@Path("/engine")
@PermitAll
public class NameServer {

	private static final Logger classLogger = LogManager.getLogger(NameServer.class);

	private static final String ERROR_TYPE = "errorType";
	private static final String INSIGHT_NOT_FOUND = "INSIGHT_NOT_FOUND";
	private static final String EXPRESSION_NOT_FOUND = "EXPRESSION_NOT_FOUND";

	/**
	 * Sends a file the caller's insight exported, as an attachment.
	 *
	 * @param request   the request, whose session holds the signed in user
	 * @param insightId the id of the caller's open insight that exported the file
	 * @param fileKey   the key the insight gave the file when it exported it
	 * @return the file, or a 400 error when the insight is not the caller's open
	 *         insight or the key names no exported file
	 */
	@GET
	@Path("/downloadFile")
	@Produces(MediaType.APPLICATION_OCTET_STREAM)
	public Response downloadFile(@Context HttpServletRequest request, @QueryParam("insightId") String insightId,
			@QueryParam("fileKey") String fileKey) {
		// the file is sent only for an insight the caller may use and the key of a
		// file it exported
		insightId = WebUtility.inputSanitizer(insightId);
		fileKey = WebUtility.inputSQLSanitizer(fileKey);

		HttpSession session = request.getSession(false);
		User user = session == null ? null : (User) session.getAttribute(Constants.SESSION_USER);
		Insight insight = ResourceUtility.getCallerInsight(insightId, user);
		if (insight == null) {
			Map<String, String> errorMap = new HashMap<>();
			errorMap.put(Constants.ERROR_MESSAGE, "Could not find the insight id");
			return WebUtility.getResponse(errorMap, 400);
		}

		try {
			String filePath = insight.getExportFileLocation(fileKey);
			File exportFile = new File(WebUtility.normalizePath(filePath));
			if (!exportFile.exists()) {
				Map<String, String> errorMap = new HashMap<>();
				errorMap.put(Constants.ERROR_MESSAGE, "Could not find the file for given file id");
				return WebUtility.getResponse(errorMap, 400);
			}

			String exportName = FilenameUtils.getName(filePath);
			return Response.status(200).entity(exportFile).header("Content-Disposition",
					WebUtility.responseHeaderValue("attachment; filename=\"" + exportName + "\"")).build();
		} catch (Exception e) {
			Map<String, String> errorMap = new HashMap<>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 400);
		}
	}

	/**
	 * Runs a pixel expression for the signed in user and answers with its output
	 * once the run finishes.
	 * <p>
	 * Body fields, as JSON or form-urlencoded:
	 * <ul>
	 * <li>{@code expression} (required) - the pixel to run; a missing closing
	 * {@code ;} is added</li>
	 * <li>{@code insightId} (optional) - the caller's open insight to run in; a new
	 * insight is made when it is missing, empty, {@code "undefined"} or
	 * {@code "new"}</li>
	 * <li>{@code tz} (optional) - the user's IANA time zone; a missing or unknown
	 * one uses the application time zone</li>
	 * </ul>
	 * The insight joins the caller's session and has the caller as its user. A run
	 * the scheduler sends runs the insight in scheduler mode, and when a load
	 * balancer cookie name is configured, the request's route goes with the job.
	 *
	 * @param request the request, whose session holds the signed in user
	 * @return the pixel output; a 401 error, ending the session, when no user is
	 *         signed in; a 400 error when the body cannot be read, the expression
	 *         is missing ({@code EXPRESSION_NOT_FOUND}) or the insight is not the
	 *         caller's open insight ({@code INSIGHT_NOT_FOUND})
	 */
	@POST
	@Path("/runPixel")
	@Consumes({ "application/x-www-form-urlencoded", "application/json" })
	@Produces("application/json;charset=utf-8")
	public Response runPixelSync(@Context HttpServletRequest request) {
		HttpSession session = request.getSession(false);
		String sessionId = null;
		String routeId = null;
		User user = null;
		Insight insight = null;

		if (session != null) {
			sessionId = session.getId();
			user = ((User) session.getAttribute(Constants.SESSION_USER));
		}

		// how did you even get past the no user in session filter?
		if (user == null) {
			if (session != null && (session.isNew() || request.isRequestedSessionIdValid())) {
				session.invalidate();
			}
			Map<String, String> errorMap = new HashMap<>();
			errorMap.put(Constants.ERROR_MESSAGE, "User session is invalid");
			return WebUtility.getResponse(errorMap, 401);
		}

		// add the route if this is server deployment
		String routeCookieName = Utility.getDIHelperProperty(Constants.LOAD_BALANCER_COOKIE_NAME);
		if (routeCookieName != null && !routeCookieName.isEmpty()) {
			Cookie[] curCookies = request.getCookies();
			if (curCookies != null) {
				for (Cookie c : curCookies) {
					classLogger.debug(">>>>> Request cookie {} with value {}", Utility.cleanLogString(c.getName()),
							Utility.cleanLogString(c.getValue()));
					if (c.getName().equals(routeCookieName)) {
						routeId = WebUtility.inputSQLSanitizer(c.getValue());
						ChromeDriverUtility.setRouteCookieValue(c.getValue());
					}
				}
			}
		}

		// Extract parameters based on content type
		String insightId = null;
		String expression = null;
		String strTz = null;

		String contentType = request.getContentType();
		if (contentType != null && contentType.toLowerCase().contains("application/json")) {
			// Handle JSON content
			try {
				StringBuilder jsonBuffer = new StringBuilder();
				String line;
				BufferedReader reader = request.getReader();
				while ((line = reader.readLine()) != null) {
					jsonBuffer.append(line);
				}

				String jsonString = jsonBuffer.toString();
				Gson gson = new GsonBuilder().disableHtmlEscaping()
						.setObjectToNumberStrategy(ToNumberPolicy.LONG_OR_DOUBLE).create();
				JsonObject jsonObject = gson.fromJson(jsonString, JsonObject.class);

				// Extract values from JSON object
				insightId = jsonObject.has("insightId") && !jsonObject.get("insightId").isJsonNull()
						? jsonObject.get("insightId").getAsString()
						: null;
				expression = jsonObject.has("expression") && !jsonObject.get("expression").isJsonNull()
						? jsonObject.get("expression").getAsString()
						: null;
				strTz = jsonObject.has("tz") && !jsonObject.get("tz").isJsonNull() ? jsonObject.get("tz").getAsString()
						: null;

				// Sanitize the extracted values
				if (insightId != null) {
					insightId = WebUtility.inputSanitizer(insightId);
				}
				if (strTz != null) {
					strTz = WebUtility.inputSQLSanitizer(strTz);
				}
			} catch (IOException e) {
				classLogger.error("Error reading JSON request body", e);
				Map<String, String> errorMap = new HashMap<>();
				errorMap.put(Constants.ERROR_MESSAGE, "Invalid JSON request body");
				return WebUtility.getResponse(errorMap, 400);
			} catch (JsonSyntaxException e) {
				classLogger.error("Error parsing JSON request body", e);
				Map<String, String> errorMap = new HashMap<>();
				errorMap.put(Constants.ERROR_MESSAGE, "Invalid JSON syntax in request body");
				return WebUtility.getResponse(errorMap, 400);
			}
		} else {
			// Handle form-urlencoded content (original approach)
			insightId = WebUtility.inputSanitizer(request.getParameter("insightId"));
			expression = request.getParameter("expression");
			strTz = WebUtility.inputSQLSanitizer(request.getParameter("tz"));
		}

		if (expression == null || (expression = expression.trim()).isEmpty()) {
			Map<String, String> errorMap = new HashMap<>();
			errorMap.put(Constants.ERROR_MESSAGE, "Must pass in 'expression' key containing the pixel to execute");
			errorMap.put(ERROR_TYPE, EXPRESSION_NOT_FOUND);
			return WebUtility.getResponse(errorMap, 400);
		}
		if (!expression.endsWith(";")) {
			expression = expression + ";";
		}

		// figure out the type of insight
		if (insightId == null || insightId.toString().isEmpty() || insightId.equals("undefined")
				|| insightId.equals("new")) {
			// need to make a new insight here
			insight = new Insight();
			insight.setBaseURL(WebUtility.getRefererURL(request));
			InsightStore.getInstance().put(insight);
			insightId = insight.getInsightId();
		} else {
			// or an open insight the caller may use
			insight = ResourceUtility.getCallerInsight(insightId, user);
			if (insight == null) {
				Map<String, String> errorMap = new HashMap<>();
				errorMap.put(Constants.ERROR_MESSAGE, "Could not find the insight id");
				errorMap.put(ERROR_TYPE, INSIGHT_NOT_FOUND);
				classLogger.error("Insight not found for insightId: {}", insightId);
				return WebUtility.getResponse(errorMap, 400);
			}
		}
		InsightStore.getInstance().addToSessionHash(sessionId, insightId);
		// set the user
		insight.setUser(user);

		// set the user timezone
		ZoneId zoneId = null;
		if (strTz == null || (strTz = strTz.trim()).isEmpty()) {
			zoneId = ZoneId.of(Utility.getApplicationTimeZoneId());
		} else {
			try {
				zoneId = ZoneId.of(strTz);
			} catch (Exception e) {
				classLogger.warn("Invalid timezone value '{}', falling back to application default", strTz, e);
				zoneId = ZoneId.of(Utility.getApplicationTimeZoneId());
			}
		}
		// need null check if security is off
		if (user != null) {
			user.setZoneId(zoneId);
		}
		// set if we are scheduler mode
		Boolean schedulerMode = ThreadStore.isSchedulerMode();
		if (schedulerMode != null) {
			insight.setSchedulerMode(schedulerMode);
		}

		return runPixelJob(insight, expression, insightId, sessionId, routeId);
	}

	/**
	 * Runs Python code for the signed in user and answers with its output once the
	 * run finishes. The code runs as the pixel {@code Py(code="...")}, with its
	 * quotes, backslashes and newlines escaped by {@link Gson#toJson(Object)}, so a
	 * caller sends plain Python and no pixel syntax.
	 * <p>
	 * Body fields, as JSON or form-urlencoded:
	 * <ul>
	 * <li>{@code code} (required) - the Python source to run</li>
	 * <li>{@code insightId} and {@code tz} (optional) - as
	 * {@link #runPixelSync(HttpServletRequest)} takes them</li>
	 * </ul>
	 *
	 * @param request the request, whose session holds the signed in user
	 * @return the output, or the errors {@link #runPixelSync(HttpServletRequest)}
	 *         answers, with a missing {@code code} as {@code EXPRESSION_NOT_FOUND}
	 */
	@POST
	@Path("/runPython")
	@Consumes({ "application/x-www-form-urlencoded", "application/json" })
	@Produces("application/json;charset=utf-8")
	public Response runPython(@Context HttpServletRequest request) {
		HttpSession session = request.getSession(false);
		String sessionId = null;
		String routeId = null;
		User user = null;
		Insight insight = null;

		if (session != null) {
			sessionId = session.getId();
			user = ((User) session.getAttribute(Constants.SESSION_USER));
		}

		// how did you even get past the no user in session filter?
		if (user == null) {
			if (session != null && (session.isNew() || request.isRequestedSessionIdValid())) {
				session.invalidate();
			}
			Map<String, String> errorMap = new HashMap<>();
			errorMap.put(Constants.ERROR_MESSAGE, "User session is invalid");
			return WebUtility.getResponse(errorMap, 401);
		}

		// add the route if this is server deployment
		String routeCookieName = Utility.getDIHelperProperty(Constants.LOAD_BALANCER_COOKIE_NAME);
		if (routeCookieName != null && !routeCookieName.isEmpty()) {
			Cookie[] curCookies = request.getCookies();
			if (curCookies != null) {
				for (Cookie c : curCookies) {
					classLogger.debug(">>>>> Request cookie {} with value {}", Utility.cleanLogString(c.getName()),
							Utility.cleanLogString(c.getValue()));
					if (c.getName().equals(routeCookieName)) {
						routeId = WebUtility.inputSQLSanitizer(c.getValue());
						ChromeDriverUtility.setRouteCookieValue(c.getValue());
					}
				}
			}
		}

		// Extract parameters based on content type
		String insightId = null;
		String code = null;
		String strTz = null;

		String contentType = request.getContentType();
		if (contentType != null && contentType.toLowerCase().contains("application/json")) {
			try {
				StringBuilder jsonBuffer = new StringBuilder();
				BufferedReader reader = request.getReader();
				String line;
				while ((line = reader.readLine()) != null) {
					jsonBuffer.append(line);
				}

				Gson gson = new GsonBuilder().disableHtmlEscaping()
						.setObjectToNumberStrategy(ToNumberPolicy.LONG_OR_DOUBLE).create();
				JsonObject jsonObject = gson.fromJson(jsonBuffer.toString(), JsonObject.class);

				insightId = jsonObject.has("insightId") && !jsonObject.get("insightId").isJsonNull()
						? jsonObject.get("insightId").getAsString()
						: null;
				code = jsonObject.has("code") && !jsonObject.get("code").isJsonNull()
						? jsonObject.get("code").getAsString()
						: null;
				strTz = jsonObject.has("tz") && !jsonObject.get("tz").isJsonNull() ? jsonObject.get("tz").getAsString()
						: null;

				if (insightId != null) {
					insightId = WebUtility.inputSanitizer(insightId);
				}
				if (strTz != null) {
					strTz = WebUtility.inputSQLSanitizer(strTz);
				}
			} catch (IOException e) {
				classLogger.error("Error reading JSON request body for /runPython", e);
				Map<String, String> errorMap = new HashMap<>();
				errorMap.put(Constants.ERROR_MESSAGE, "Invalid JSON request body");
				return WebUtility.getResponse(errorMap, 400);
			} catch (JsonSyntaxException e) {
				classLogger.error("Error parsing JSON request body for /runPython", e);
				Map<String, String> errorMap = new HashMap<>();
				errorMap.put(Constants.ERROR_MESSAGE, "Invalid JSON syntax in request body");
				return WebUtility.getResponse(errorMap, 400);
			}
		} else {
			insightId = WebUtility.inputSanitizer(request.getParameter("insightId"));
			code = request.getParameter("code");
			strTz = WebUtility.inputSQLSanitizer(request.getParameter("tz"));
		}

		if (code == null || code.trim().isEmpty()) {
			Map<String, String> errorMap = new HashMap<>();
			errorMap.put(Constants.ERROR_MESSAGE, "Must pass in 'code' containing the python code to execute");
			errorMap.put(ERROR_TYPE, EXPRESSION_NOT_FOUND);
			return WebUtility.getResponse(errorMap, 400);
		}

		// Wrap the python source as the pixel expression Py(code="...");
		// Gson handles escaping for embedded quotes, backslashes, and newlines.
		Gson pixelGson = new GsonBuilder().disableHtmlEscaping().create();
		String expression = "Py(code=" + pixelGson.toJson(code) + ");";

		// figure out the type of insight - reuse if existing, otherwise transient
		if (insightId == null || insightId.isEmpty() || insightId.equals("undefined") || insightId.equals("new")) {
			insight = new Insight();
			insight.setBaseURL(WebUtility.getRefererURL(request));
			InsightStore.getInstance().put(insight);
			insightId = insight.getInsightId();
		} else {
			insight = ResourceUtility.getCallerInsight(insightId, user);
			if (insight == null) {
				Map<String, String> errorMap = new HashMap<>();
				errorMap.put(Constants.ERROR_MESSAGE, "Could not find the insight id");
				errorMap.put(ERROR_TYPE, INSIGHT_NOT_FOUND);
				classLogger.error("Insight not found for insightId: {}", insightId);
				return WebUtility.getResponse(errorMap, 400);
			}
		}
		InsightStore.getInstance().addToSessionHash(sessionId, insightId);
		insight.setUser(user);

		// set the user timezone
		ZoneId zoneId = null;
		if (strTz == null || (strTz = strTz.trim()).isEmpty()) {
			zoneId = ZoneId.of(Utility.getApplicationTimeZoneId());
		} else {
			try {
				zoneId = ZoneId.of(strTz);
			} catch (Exception e) {
				classLogger.warn("Invalid timezone value '{}', falling back to application default", strTz, e);
				zoneId = ZoneId.of(Utility.getApplicationTimeZoneId());
			}
		}
		if (user != null) {
			user.setZoneId(zoneId);
		}

		// set if we are scheduler mode
		Boolean schedulerMode = ThreadStore.isSchedulerMode();
		if (schedulerMode != null) {
			insight.setSchedulerMode(schedulerMode);
		}

		return runPixelJob(insight, expression, insightId, sessionId, routeId);
	}

	/**
	 * Runs one reactor as an MCP tool call for the signed in user and answers in
	 * JSON-RPC 2.0. The body is a {@code tools/call} request: {@code params.name}
	 * names the reactor, and {@code params.arguments} holds its inputs, which
	 * become the reactor's pixel through its tool input schema.
	 * {@code _meta.insightId} names the caller's open insight to run in, and a new
	 * insight is made when it is missing, empty, {@code "undefined"} or
	 * {@code "new"}; {@code _meta.tz} sets the user's time zone.
	 *
	 * @param request the request, whose session holds the signed in user
	 * @return a {@code result} whose {@code content} holds the reactor output as
	 *         one text item; a JSON-RPC error with
	 *         {@link MCPErrorCode#RESOURCE_ACCESS_DENIED} and status 401 when no
	 *         user is signed in, {@link MCPErrorCode#PARSE_ERROR} and status 400
	 *         when the body is not JSON, or the tool's error code, else
	 *         {@link MCPErrorCode#TOOL_EXECUTION_FAILED}, and status 400 when the
	 *         reactor fails, its message redacted of secrets; a 400
	 *         {@code INSIGHT_NOT_FOUND} error when the insight is not the caller's
	 *         open insight
	 */
	@POST
	@Path("/runReactorMCP")
	@Consumes({ "application/json" })
	@Produces("application/json;charset=utf-8")
	public Response runReactorMCP(@Context HttpServletRequest request) {
		/*
		 * Simpler way of running pixel reactor { "jsonrpc": "2.0", "id":
		 * "unique-request-id", "method": "tools/call", "params": { "name":
		 * "reactorName", "arguments": { "param1": "value1", "param2": "value2" } },
		 * "_meta":{ "insightId":"insightId", "tz":"timezone" } }
		 */

		JSONObject response = new JSONObject();
		JSONObject root = null;

		HttpSession session = request.getSession(false);
		String sessionId = null;
		String routeId = null;
		User user = null;
		Insight insight = null;

		if (session != null) {
			sessionId = session.getId();
			user = ((User) session.getAttribute(Constants.SESSION_USER));
		}

		// how did you even get past the no user in session filter?
		if (user == null) {
			if (session != null && (session.isNew() || request.isRequestedSessionIdValid())) {
				session.invalidate();
			}
			response.put("id", "null");
			response.put("jsonrpc", "2.0");
			JSONObject error = new JSONObject();
			error.put("code", MCPErrorCode.RESOURCE_ACCESS_DENIED.getCode());
			error.put("message", "User session is invalid or expired");
			response.put("error", error);

			return Response.status(401).entity(response.toString())
					.header("Cache-Control",
							"no-store, no-cache, must-revalidate, max-age=0, post-check=0, pre-check=0")
					.header("Pragma", "no-cache").build();
		}

		// add the route if this is server deployment
		String routeCookieName = Utility.getDIHelperProperty(Constants.LOAD_BALANCER_COOKIE_NAME);
		if (routeCookieName != null && !routeCookieName.isEmpty()) {
			Cookie[] curCookies = request.getCookies();
			if (curCookies != null) {
				for (Cookie c : curCookies) {
					classLogger.debug(">>>>> Request cookie {} with value {}", Utility.cleanLogString(c.getName()),
							Utility.cleanLogString(c.getValue()));
					if (c.getName().equals(routeCookieName)) {
						routeId = WebUtility.inputSQLSanitizer(c.getValue());
						ChromeDriverUtility.setRouteCookieValue(c.getValue());
					}
				}
			}
		}

		// Extract parameters from meta
		String insightId = null;
		String strTz = null;

		try {
			// Handle JSON content
			StringBuilder jsonBuffer = new StringBuilder();
			String line;
			BufferedReader reader = request.getReader();
			while ((line = reader.readLine()) != null) {
				jsonBuffer.append(line);
			}

			root = new JSONObject(jsonBuffer.toString());
		} catch (IOException | org.json.JSONException e) {
			classLogger.error("Failed to parse MCP request JSON", e);
			/*
			 * { "jsonrpc": "2.0", "id": null, "error": { "code": -32700, "message":
			 * "Parse error - Invalid JSON was received by the server" } }
			 */
			response.put("id", "null");
			response.put("jsonrpc", "2.0");
			JSONObject error = new JSONObject();
			error.put("code", MCPErrorCode.PARSE_ERROR.getCode());
			error.put("message", MCPErrorCode.PARSE_ERROR.getDescription());
			response.put("error", error);

			return Response.status(400).entity(response.toString())
					.header("Cache-Control",
							"no-store, no-cache, must-revalidate, max-age=0, post-check=0, pre-check=0")
					.header("Pragma", "no-cache").build();
		}

		JSONObject meta = null;
		if (root.has("_meta")) {
			meta = root.getJSONObject("_meta");
		}

		// Sanitize the extracted values
		if (meta != null && meta.has("insightId")) {
			insightId = WebUtility.inputSanitizer(meta.getString("insightId"));
		}
		if (meta != null && meta.has("tz")) {
			strTz = WebUtility.inputSQLSanitizer(meta.getString("tz"));
		}

		String uuid = GUID.v7().toUUID().toString();
		// figure out the type of insight
		if (insightId == null || insightId.toString().isEmpty() || insightId.equals("undefined")
				|| insightId.equals("new")) {
			// need to make a new insight here
			insight = new Insight();
			insight.setBaseURL(WebUtility.getRefererURL(request));
			InsightStore.getInstance().put(insight);
			insightId = insight.getInsightId();
		} else {
			// or an open insight the caller may use
			insight = ResourceUtility.getCallerInsight(insightId, user);
			if (insight == null) {
				Map<String, String> errorMap = new HashMap<>();
				errorMap.put(Constants.ERROR_MESSAGE, "Could not find the insight id");
				errorMap.put(ERROR_TYPE, INSIGHT_NOT_FOUND);
				classLogger.error("Insight not found for insightId: {}", insightId);
				return WebUtility.getResponse(errorMap, 400);
			}
		}
		InsightStore.getInstance().addToSessionHash(sessionId, insightId);
		// set the user
		insight.setUser(user);

		// set the user timezone
		ZoneId zoneId = null;
		if (strTz == null || (strTz = strTz.trim()).isEmpty()) {
			zoneId = ZoneId.of(Utility.getApplicationTimeZoneId());
		} else {
			try {
				zoneId = ZoneId.of(strTz);
			} catch (Exception e) {
				classLogger.warn("Invalid timezone value '{}', falling back to application default", strTz, e);
				zoneId = ZoneId.of(Utility.getApplicationTimeZoneId());
			}
		}
		// need null check if security is off
		if (user != null) {
			user.setZoneId(zoneId);
		}
		// set if we are scheduler mode
		Boolean schedulerMode = ThreadStore.isSchedulerMode();
		if (schedulerMode != null) {
			insight.setSchedulerMode(schedulerMode);
		}

		// set in thread
		ThreadStore.setInsightId(insight.getInsightId());
		ThreadStore.setSessionId(sessionId);
		ThreadStore.setRouteId(routeId);
		ThreadStore.setJobId(uuid);
		ThreadStore.setUser(insight.getUser());
		try {
			String reactorName = root.getJSONObject("params").getString("name");
			JSONObject arguments = root.getJSONObject("params").getJSONObject("arguments");

			int statusCode = 200;
			IReactor thisReactor = ReactorFactory.getReactor(insight, reactorName, null, insight.getCurrentFrame());
			JSONObject reactorToolMCP = thisReactor.asMcpTool();
			// get everything else
			JSONObject reactorProperties = ((JSONObject) reactorToolMCP.get("inputSchema")).getJSONObject("properties");
			try {
				String retObject = MCPUtility.runPixelTool(null, insight, reactorName, reactorProperties,
						arguments.toMap());
				Map<String, Object> resultMap = new HashMap<>();
				List<Map<String, Object>> contentList = new ArrayList<>();
				Map<String, Object> contentMap = new HashMap<>();
				contentMap.put("type", "text");
				contentMap.put("text", retObject);

				contentList.add(contentMap);
				resultMap.put("content", contentList);
				resultMap.put("isError", false);
				response.put("result", resultMap);
			} catch (SemossMCPException e) {
				classLogger.error("MCP tool execution failed: {}", e.getMessage(), e);
				statusCode = 400;
				/*
				 * { "jsonrpc": "2.0", "id": 3, "error": { "code": <example code>, "message":
				 * <example message> } }
				 */
				JSONObject error = new JSONObject();
				error.put("code", e.getError().getCode());
				if (e.getMessage() != null) {
					error.put("message", SecretRedactor.redactError(e.getMessage()));
				} else {
					error.put("message", e.getError().getDescription());
				}
				response.put("error", error);
			} catch (Exception e) {
				classLogger.error("Unexpected error during MCP tool execution", e);
				statusCode = 400;
				JSONObject error = new JSONObject();
				error.put("code", MCPErrorCode.TOOL_EXECUTION_FAILED.getCode());
				if (e.getMessage() != null) {
					error.put("message", SecretRedactor.redactError(e.getMessage()));
				} else {
					error.put("message", MCPErrorCode.TOOL_EXECUTION_FAILED.getDescription());
				}
				response.put("error", error);
			}

			return Response.status(statusCode).entity(response.toString())
					.header("Cache-Control",
							"no-store, no-cache, must-revalidate, max-age=0, post-check=0, pre-check=0")
					.header("Pragma", "no-cache").build();
		} finally {
			ThreadStore.remove();
		}
	}

	/**
	 * Answers with the pipeline of the caller's open insight, named by the form
	 * field {@code insightId}: its recipe as pipeline metadata, built by
	 * {@link PixelUtility#generatePipeline(Insight)}.
	 *
	 * @param request the request, whose session holds the signed in user
	 * @return the pipeline; a 401 error when no user is signed in; a 400 error when
	 *         the insight is not the caller's open insight
	 *         ({@code INSIGHT_NOT_FOUND}) or the pipeline cannot be built
	 */
	@POST
	@Path("/getPipeline")
	@Produces("application/json;charset=utf-8")
	public Response getPixelPipelinePlan(@Context HttpServletRequest request) {
		HttpSession session = request.getSession(false);
		String sessionId = null;
		User user = null;

		if (session != null) {
			sessionId = session.getId();
			user = ((User) session.getAttribute(Constants.SESSION_USER));
		}

		if (user == null) {
			Map<String, String> errorMap = new HashMap<>();
			errorMap.put(Constants.ERROR_MESSAGE, "User session is invalid");
			classLogger.debug("User session is invalid");
			return WebUtility.getResponse(errorMap, 401);
		}

		String insightId = WebUtility.inputSanitizer(request.getParameter("insightId"));
		Insight insight = ResourceUtility.getCallerInsight(insightId, user);
		if (insight == null) {
			Map<String, String> errorMap = new HashMap<>();
			errorMap.put(Constants.ERROR_MESSAGE, "Could not find the insight id");
			errorMap.put(ERROR_TYPE, INSIGHT_NOT_FOUND);
			classLogger.error("Insight not found for insightId: {}", insightId);
			return WebUtility.getResponse(errorMap, 400);
		}

		// set the user
		insight.setUser(user);
		// set in thread
		ThreadStore.setInsightId(insightId);
		ThreadStore.setSessionId(sessionId);
		ThreadStore.setUser(user);
		try {
			return getInsightPipeline(insight);
		} finally {
			ThreadStore.remove();
		}
	}

	/**
	 * Runs a pixel expression as a job on the insight, waits for it to finish and
	 * answers with its output. The job id is the insight id. When the run ends the
	 * job is marked complete, and the job and its messages are removed from the
	 * {@link PixelJobManager}.
	 *
	 * @param insight    the insight to run in
	 * @param expression the pixel to run
	 * @param insightId  the insight's id, used as the job id
	 * @param sessionId  the caller's session id
	 * @param routeId    the load balancer route of the request, or null
	 * @return the pixel output, or a 500 error with the failure message, redacted
	 *         of secrets
	 */
	public static Response runPixelJob(Insight insight, String expression, String insightId, String sessionId,
			String routeId) {
		PixelJobManager manager = PixelJobManager.getManager();
		PixelJobRunner jobRunner = manager.makeJob(WebUtility.inputSanitizer(insightId), insight, sessionId, routeId);
		String jobId = jobRunner.getJobId();
		jobRunner.addPixel(expression);
		jobRunner.run();
		PixelRunner pixelRunner = jobRunner.getRunner();

		try {
			return Response.status(200).entity(PixelStreamUtility.collectPixelData(pixelRunner, jobRunner))
					.header("Cache-Control",
							"no-store, no-cache, must-revalidate, max-age=0, post-check=0, pre-check=0")
					.header("Pragma", "no-cache").build();
		} catch (Exception e) {
			Map<String, Object> error = new HashMap<>();
			error.put(ERROR_TYPE, "unknown");
			error.put("message", SecretRedactor.redactError(e.getMessage()));
			return Response.status(500).entity(error)
					.header("Cache-Control",
							"no-store, no-cache, must-revalidate, max-age=0, post-check=0, pre-check=0")
					.header("Pragma", "no-cache").build();
		} finally {
			jobRunner.setStatus(PixelJobStatus.COMPLETE);
			manager.clearJob(jobId);
			manager.removeJob(jobId);
			// dont do this
			// let the clearing happen from the UserSessionLoader
			// so that we also close any user processes that exist
			// if(insight.isTemporaryInsight()) {
			// InsightStore.getInstance().removeFromSessionHash(WebUtility.inputSQLSanitizer(sessionId),
			// WebUtility.inputSQLSanitizer(insightId));
			// }
		}
	}

	/**
	 * Answers with the insight's pipeline, built by
	 * {@link PixelUtility#generatePipeline(Insight)} while holding the insight's
	 * lock.
	 *
	 * @param insight the insight
	 * @return the pipeline as JSON, or a 400 error with the failure message
	 */
	public static Response getInsightPipeline(final Insight insight) {
		synchronized (insight) {
			try {
				return Response.status(200)
						.entity(GsonUtility.getDefaultGson().toJson(PixelUtility.generatePipeline(insight))).build();
			} catch (Exception e) {
				classLogger.error("Failed to generate pipeline for insight", e);
				Map<String, String> errorMap = new HashMap<>();
				errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
				return WebUtility.getResponse(errorMap, 400);
			}
		}
	}

	/**
	 * Starts a pixel expression as a job for the signed in user and answers with
	 * the job id at once. The job runs on a virtual thread of its own, and its id
	 * is marked on the caller's session: the job endpoints ({@code /status},
	 * {@code /console}, {@code /error}, {@code /pixelJobStreaming}, {@code /result}
	 * and {@code /terminate}) serve the job only to that session.
	 * <p>
	 * Body fields, as JSON or form-urlencoded: {@code expression} (required), and
	 * {@code insightId} and {@code tz} (optional), as
	 * {@link #runPixelSync(HttpServletRequest)} takes them.
	 *
	 * @param request the request, whose session holds the signed in user
	 * @return the job id under {@code jobId}; a 401 error when no user is signed
	 *         in; a 400 error when the body cannot be read, the expression is
	 *         missing ({@code EXPRESSION_NOT_FOUND}) or the insight is not the
	 *         caller's open insight ({@code INSIGHT_NOT_FOUND})
	 */
	@POST
	@Path("runPixelAsync")
	@Consumes({ "application/x-www-form-urlencoded", "application/json" })
	@Produces("application/json;charset=utf-8")
	public Response runPixelAsync(@Context HttpServletRequest request) {
		HttpSession session = request.getSession(false);
		String sessionId = null;
		String routeId = null;
		User user = null;
		Insight insight = null;

		if (session != null) {
			sessionId = WebUtility.inputSQLSanitizer(session.getId());
			user = ((User) session.getAttribute(Constants.SESSION_USER));
		}

		if (user == null) {
			Map<String, String> errorMap = new HashMap<>();
			errorMap.put(Constants.ERROR_MESSAGE, "User session is invalid");
			classLogger.debug("User session is invalid");
			return WebUtility.getResponse(errorMap, 401);
		}

		// add the route if this is server deployment
		String routeCookieName = Utility.getDIHelperProperty(Constants.LOAD_BALANCER_COOKIE_NAME);
		if (routeCookieName != null && !routeCookieName.isEmpty()) {
			Cookie[] curCookies = request.getCookies();
			if (curCookies != null) {
				for (Cookie c : curCookies) {
					classLogger.debug(">>>>> Request cookie {} with value {}", Utility.cleanLogString(c.getName()),
							Utility.cleanLogString(c.getValue()));
					if (c.getName().equals(routeCookieName)) {
						routeId = WebUtility.inputSQLSanitizer(c.getValue());
						ChromeDriverUtility.setRouteCookieValue(c.getValue());
					}
				}
			}
		}

		// Extract parameters based on content type
		String insightId = null;
		String expression = null;
		String strTz = null;

		String contentType = request.getContentType();
		if (contentType != null && contentType.toLowerCase().contains("application/json")) {
			// Handle JSON content
			try {
				StringBuilder jsonBuffer = new StringBuilder();
				String line;
				BufferedReader reader = request.getReader();
				while ((line = reader.readLine()) != null) {
					jsonBuffer.append(line);
				}

				String jsonString = jsonBuffer.toString();
				Gson gson = new GsonBuilder().disableHtmlEscaping()
						.setObjectToNumberStrategy(ToNumberPolicy.LONG_OR_DOUBLE).create();
				JsonObject jsonObject = gson.fromJson(jsonString, JsonObject.class);

				// Extract values from JSON object
				insightId = jsonObject.has("insightId") && !jsonObject.get("insightId").isJsonNull()
						? jsonObject.get("insightId").getAsString()
						: null;
				expression = jsonObject.has("expression") && !jsonObject.get("expression").isJsonNull()
						? jsonObject.get("expression").getAsString()
						: null;
				strTz = jsonObject.has("tz") && !jsonObject.get("tz").isJsonNull() ? jsonObject.get("tz").getAsString()
						: null;

				// Sanitize the extracted values
				if (insightId != null) {
					insightId = WebUtility.inputSanitizer(insightId);
				}
				if (strTz != null) {
					strTz = WebUtility.inputSQLSanitizer(strTz);
				}
			} catch (IOException e) {
				classLogger.error("Error reading JSON request body", e);
				Map<String, String> errorMap = new HashMap<>();
				errorMap.put(Constants.ERROR_MESSAGE, "Invalid JSON request body");
				return WebUtility.getResponse(errorMap, 400);
			} catch (JsonSyntaxException e) {
				classLogger.error("Error parsing JSON request body", e);
				Map<String, String> errorMap = new HashMap<>();
				errorMap.put(Constants.ERROR_MESSAGE, "Invalid JSON syntax in request body");
				return WebUtility.getResponse(errorMap, 400);
			}
		} else {
			// Handle form-urlencoded content (original approach)
			insightId = WebUtility.inputSanitizer(request.getParameter("insightId"));
			expression = request.getParameter("expression");
			strTz = WebUtility.inputSQLSanitizer(request.getParameter("tz"));
		}

		if (expression == null || (expression = expression.trim()).isEmpty()) {
			Map<String, String> errorMap = new HashMap<>();
			errorMap.put(Constants.ERROR_MESSAGE, "Must pass in 'expression' key containing the pixel to execute");
			errorMap.put(ERROR_TYPE, EXPRESSION_NOT_FOUND);
			return WebUtility.getResponse(errorMap, 400);
		}
		if (!expression.endsWith(";")) {
			expression = expression + ";";
		}

		// figure out the type of insight
		if (insightId == null || insightId.toString().isEmpty() || insightId.equals("undefined")
				|| insightId.equals("new")) {
			// need to make a new insight here
			insight = new Insight();
			insight.setBaseURL(WebUtility.getRefererURL(request));
			InsightStore.getInstance().put(insight);
			insightId = insight.getInsightId();
		} else {
			// or an open insight the caller may use
			insight = ResourceUtility.getCallerInsight(insightId, user);
			if (insight == null) {
				Map<String, String> errorMap = new HashMap<>();
				errorMap.put(Constants.ERROR_MESSAGE, "Could not find the insight id");
				errorMap.put(ERROR_TYPE, INSIGHT_NOT_FOUND);
				classLogger.error("Insight not found for insightId: {}", insightId);
				return WebUtility.getResponse(errorMap, 400);
			}
		}
		InsightStore.getInstance().addToSessionHash(sessionId, insightId);

		// set the user timezone
		ZoneId zoneId = null;
		if (strTz == null || (strTz = strTz.trim()).isEmpty()) {
			zoneId = ZoneId.of(Utility.getApplicationTimeZoneId());
		} else {
			try {
				zoneId = ZoneId.of(strTz);
			} catch (Exception e) {
				classLogger.warn("Invalid timezone value '{}', falling back to application default", strTz, e);
				zoneId = ZoneId.of(Utility.getApplicationTimeZoneId());
			}
		}
		// need null check if security is off
		if (user != null) {
			user.setZoneId(zoneId);
		}

		insight.setUser(user);
		PixelJobManager manager = PixelJobManager.getManager();
		PixelJobRunner jobRunner = manager.makeJob(insight, sessionId, routeId);
		jobRunner.addPixel(expression);
		// set the job id in the session
		// this is required so you can call /result only within the same session
		session.setAttribute(jobRunner.getJobId(), "TRUE");
		Thread.ofVirtual().start(jobRunner);

		Map<String, String> dataReturn = new HashMap<>();
		dataReturn.put("jobId", jobRunner.getJobId());
		return WebUtility.getResponse(dataReturn, 200);
	}

	/**
	 * Answers with the output of a job {@link #runPixelAsync(HttpServletRequest)}
	 * started for the caller's session. A caller asks once {@code /status} reports
	 * the job finished ({@code ProgressComplete}): the output is streamed, and the
	 * job, its messages and its mark on the session are removed, so a job's result
	 * is read once.
	 *
	 * @param form    the form, whose {@code jobId} names the job
	 * @param request the request
	 * @return the job output, or {@code "NULL"} when the caller's session did not
	 *         start the job or already read its result
	 */
	@POST
	@Path("/result")
	@Produces("application/json")
	public StreamingOutput result(MultivaluedMap<String, String> form, @Context HttpServletRequest request) {
		HttpSession session = request.getSession(true);
		String jobId = WebUtility.inputSQLSanitizer(form.getFirst("jobId"));
		if (session.getAttribute(jobId) == null) {
			classLogger.warn("Result requested for jobId '{}' which does not exist in the session", jobId);
			return WebUtility.getSO("NULL");
		}
		session.removeAttribute(jobId);

		PixelJobRunner jobRunner = PixelJobManager.getManager().getJob(jobId);
		PixelRunner dataReturn = PixelJobManager.getManager().getOutput(jobId);
		try {
			return PixelStreamUtility.collectPixelData(dataReturn, jobRunner);
		} finally {
			PixelJobManager.getManager().clearJob(jobId);
			PixelJobManager.getManager().removeJob(jobId);
		}
	}

	/**
	 * Answers with the status of a job the caller's session started.
	 *
	 * @param form    the form, whose {@code jobId} names the job
	 * @param request the request
	 * @return the job's {@link PixelJobStatus} value, {@code UnknownJob} when the
	 *         job is gone, or {@code "NULL"} when the caller's session did not
	 *         start the job
	 */
	@POST
	@Path("/status")
	@Produces("application/json")
	public Response status(MultivaluedMap<String, String> form, @Context HttpServletRequest request) {
		Object dataReturn = "NULL";
		HttpSession session = request.getSession(true);
		String jobId = WebUtility.inputSQLSanitizer(form.getFirst("jobId"));
		if (session.getAttribute(jobId) != null) {
			PixelJobRunner jobRunner = PixelJobManager.getManager().getJob(jobId);
			if (jobRunner == null) {
				dataReturn = PixelJobStatus.UNKNOWN_JOB.getValue();
			} else {
				dataReturn = jobRunner.getStatus();
			}
		}
		return WebUtility.getResponseNoCache(dataReturn, 200);
	}

	/**
	 * Answers with the standard output a job wrote since the last call, for a job
	 * the caller's session started.
	 *
	 * @param form    the form, whose {@code jobId} names the job
	 * @param request the request
	 * @return the job status under {@code status} and the new output lines under
	 *         {@code message}; {@code UnknownJob} and no lines when the caller's
	 *         session did not start the job
	 */
	@POST
	@Path("/console")
	@Produces("application/json")
	public Response console(MultivaluedMap<String, String> form, @Context HttpServletRequest request) {
		String jobId = WebUtility.inputSQLSanitizer(form.getFirst("jobId"));
		if (!sessionStartedJob(request, jobId)) {
			return unknownJob(new ArrayList<>());
		}
		PixelJobRunner jobRunner = PixelJobManager.getManager().getJob(jobId);
		List<String> console = PixelJobManager.getManager().getStdOut(jobId);
		Map<String, Object> dataReturn = new HashMap<>();
		dataReturn.put("status", jobRunner == null ? PixelJobStatus.UNKNOWN_JOB.getValue() : jobRunner.getStatus());
		dataReturn.put("message", console);
		return WebUtility.getResponseNoCache(dataReturn, 200);
	}

	/**
	 * Answers with the standard error a job wrote since the last call, for a job
	 * the caller's session started.
	 *
	 * @param form    the form, whose {@code jobId} names the job
	 * @param request the request
	 * @return the job status under {@code status} and the new error lines under
	 *         {@code message}; {@code UnknownJob} and no lines when the caller's
	 *         session did not start the job
	 */
	@POST
	@Path("/error")
	@Produces("application/json")
	public Response error(MultivaluedMap<String, String> form, @Context HttpServletRequest request) {
		String jobId = WebUtility.inputSQLSanitizer(form.getFirst("jobId"));
		if (!sessionStartedJob(request, jobId)) {
			return unknownJob(new ArrayList<>());
		}
		PixelJobRunner jobRunner = PixelJobManager.getManager().getJob(jobId);
		List<String> console = PixelJobManager.getManager().getError(jobId);
		Map<String, Object> dataReturn = new HashMap<>();
		dataReturn.put("status", jobRunner == null ? PixelJobStatus.UNKNOWN_JOB.getValue() : jobRunner.getStatus());
		dataReturn.put("message", console);
		return WebUtility.getResponseNoCache(dataReturn, 200);
	}

	/**
	 * Answers with the partial text output of a job the caller's session started:
	 * all of it under {@code total}, and what arrived since the last call under
	 * {@code new}.
	 *
	 * @param form    the form, whose {@code jobId} names the job
	 * @param request the request
	 * @return the job status under {@code status} and the partial output under
	 *         {@code message}; {@code UnknownJob} and an empty map when the
	 *         caller's session did not start the job
	 * @deprecated use
	 *             {@link #pixelJobStreaming(MultivaluedMap, HttpServletRequest)}
	 */
	@POST
	@Path("/partial")
	@Produces("application/json")
	@Deprecated
	public Response partial(MultivaluedMap<String, String> form, @Context HttpServletRequest request) {
		String jobId = WebUtility.inputSQLSanitizer(form.getFirst("jobId"));
		if (!sessionStartedJob(request, jobId)) {
			return unknownJob(new HashMap<>());
		}
		PixelJobRunner jobRunner = PixelJobManager.getManager().getJob(jobId);
		Map<String, String> console = PixelJobManager.getManager().getPartial(jobId);
		Map<String, Object> dataReturn = new HashMap<>();
		dataReturn.put("status", jobRunner == null ? PixelJobStatus.UNKNOWN_JOB.getValue() : jobRunner.getStatus());
		dataReturn.put("message", console);
		return WebUtility.getResponseNoCache(dataReturn, 200);
	}

	/**
	 * Answers with the stream events a job sent since the last call, for a job the
	 * caller's session started.
	 *
	 * @param form    the form, whose {@code jobId} names the job
	 * @param request the request
	 * @return the job status under {@code status} and the new events, oldest first,
	 *         under {@code message}; {@code UnknownJob} and no events when the
	 *         caller's session did not start the job
	 */
	@POST
	@Path("/pixelJobStreaming")
	@Produces("application/json")
	public Response pixelJobStreaming(MultivaluedMap<String, String> form, @Context HttpServletRequest request) {
		String jobId = WebUtility.inputSQLSanitizer(form.getFirst("jobId"));
		if (!sessionStartedJob(request, jobId)) {
			return unknownJob(new ArrayList<>());
		}
		PixelJobRunner jobRunner = PixelJobManager.getManager().getJob(jobId);
		List<Map<String, Object>> console = PixelJobManager.getManager().getStreamOut(jobId);
		Map<String, Object> dataReturn = new HashMap<>();
		dataReturn.put("status", jobRunner == null ? PixelJobStatus.UNKNOWN_JOB.getValue() : jobRunner.getStatus());
		dataReturn.put("message", console);
		return WebUtility.getResponseNoCache(dataReturn, 200);
	}

	/**
	 * Answers an agent run poll with the run's snapshot and the stream events
	 * buffered since the last poll. The events are taken out of the buffer, so each
	 * one goes to one poll. Only the run's owner reads it: the run store looks the
	 * run up for the signed in user, so another person's run answers as one that
	 * does not exist.
	 *
	 * @param form    the form, whose {@code runId} names the run
	 * @param request the request, whose session holds the signed in user
	 * @return the snapshot under {@code run}, the events, oldest first, under
	 *         {@code events}, and the count of events the buffer dropped for
	 *         overflow since the last poll under {@code droppedEvents}; a 400 error
	 *         when no run id is sent, a 401 error when no user is signed in, and a
	 *         404 error when the user has no run with the id
	 */
	@POST
	@Path("/agentRunStreaming")
	@Produces("application/json")
	public Response agentRunStreaming(MultivaluedMap<String, String> form, @Context HttpServletRequest request) {
		// The run the poll asks about; a poll without one is a bad request
		String runId = WebUtility.inputSQLSanitizer(form.getFirst("runId"));
		if (runId == null || runId.trim().isEmpty()) {
			Map<String, Object> errorRet = new HashMap<>();
			errorRet.put("errorMessage", "runId is required");
			return WebUtility.getResponseNoCache(errorRet, 400);
		}
		// Only a signed in user may poll: no session, or no user on it, is refused
		HttpSession session = request.getSession(false);
		User user = session == null ? null : (User) session.getAttribute(Constants.SESSION_USER);
		if (user == null) {
			Map<String, Object> errorRet = new HashMap<>();
			errorRet.put("errorMessage", "Agent run streaming requires an authenticated user");
			return WebUtility.getResponseNoCache(errorRet, 401);
		}
		// An insight that carries only the user, for the run store to scope by
		Insight authInsight = new Insight();
		authInsight.setUser(user);
		try {
			// Ownership check happens here: the run store scopes by the insight user,
			// so another user's runId behaves like an unknown run.
			Map<String, Object> runSnapshot = AgentRunService.get().getRunSnapshot(runId.trim(), authInsight);
			// The events buffered since the last poll are taken out, so each one goes
			// to one poll only; none when this server holds no session for the run
			AgentRunStreamService.DrainResult drained = AgentRunStreamService.get().drain(runId.trim());
			// The run's snapshot, the drained events, oldest first, and how many events
			// the buffer dropped for overflow since the last poll
			Map<String, Object> dataReturn = new HashMap<>();
			dataReturn.put("run", runSnapshot);
			dataReturn.put("events", drained.getEvents());
			dataReturn.put("droppedEvents", drained.getDroppedEvents());
			return WebUtility.getResponseNoCache(dataReturn, 200);
		} catch (SecurityException e) {
			// The run store found no signed in user on the insight
			Map<String, Object> errorRet = new HashMap<>();
			errorRet.put("errorMessage", "Agent run streaming requires an authenticated user");
			return WebUtility.getResponseNoCache(errorRet, 401);
		} catch (IllegalArgumentException e) {
			// No run with this id for this user: another user's run reads as missing
			Map<String, Object> errorRet = new HashMap<>();
			errorRet.put("errorMessage", "No agent run found for runId=" + runId);
			return WebUtility.getResponseNoCache(errorRet, 404);
		}
	}

	/**
	 * Stops a job the caller's session started, as
	 * {@link prerna.reactor.StopPixelExecutionReactor} does: the job's subscribers
	 * get a {@code job-cancelled} stream event, the job is asked to cancel, the
	 * user's Python process stops its part of the job, and an agent run also stops
	 * its subagents and its CLI sidecar. Once the job has stopped, it and its
	 * messages are removed.
	 *
	 * @param form    the form, whose {@code jobId} names the job
	 * @param request the request, whose session holds the signed in user
	 * @return whether the job was asked to cancel, had already ended or was not
	 *         found; {@code "NULL"} when the caller's session did not start the job
	 *         or the job runs in another person's insight
	 */
	@POST
	@Path("/terminate")
	@Produces("application/json")
	public StreamingOutput terminate(MultivaluedMap<String, String> form, @Context HttpServletRequest request) {
		String jobId = WebUtility.inputSQLSanitizer(form.getFirst("jobId"));
		// a job another session started answers as result does for one
		if (!sessionStartedJob(request, jobId)) {
			return WebUtility.getSO("NULL");
		}
		PixelJobManager manager = PixelJobManager.getManager();
		PixelJobRunner jobRunner = manager.getJob(jobId);
		if (jobRunner == null) {
			return WebUtility.getSO("Pixel job " + jobId + " not found");
		}
		// only the owner of the insight the job runs in stops it
		User user = (User) request.getSession(false).getAttribute(Constants.SESSION_USER);
		Insight jobInsight = jobRunner.getInsight();
		if (jobInsight == null || !jobInsight.belongsTo(user)) {
			return WebUtility.getSO("NULL");
		}

		// a terminal stream event, so a subscriber sees the cancel without polling the
		// status
		JobStreamEnvelopes.jobCancelled(jobId, "user-requested");
		InterruptResult interruptResult = manager.interruptThread(jobId);
		// the user's Python process stops its part of the job
		SocketClient pySocketClient = user.getPythonSocketClient(false);
		if (pySocketClient != null) {
			pySocketClient.interruptInsightJob(jobInsight.getInsightId(), jobId);
		}
		// an agent run also stops its subagents and its CLI sidecar; other jobs have
		// neither
		AgentCancelHook.onStop(jobId);

		// the job and its messages are removed once it has stopped
		Thread.ofVirtual().name("pixel-job-cleanup-" + jobId).start(() -> {
			try {
				jobRunner.joinExecution();
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			} finally {
				manager.clearJob(jobId);
				manager.removeJob(jobId);
			}
		});

		return switch (interruptResult) {
		case CANCEL_REQUESTED -> WebUtility.getSO("Cancel requested for pixel job " + jobId);
		case ALREADY_DONE -> WebUtility.getSO("Pixel job " + jobId + " already completed");
		case NOT_FOUND -> WebUtility.getSO("Pixel job " + jobId + " not found");
		};
	}

	/**
	 * Returns whether the caller's session started this job: runPixelAsync marks
	 * each job it starts on the session that asked for it. The job endpoints serve
	 * only those jobs, so a caller cannot read, drain or clear another session's
	 * job by sending its id.
	 *
	 * @param request the request
	 * @param jobId   the job id the caller sent, or null
	 * @return true when the session started the job
	 */
	private static boolean sessionStartedJob(HttpServletRequest request, String jobId) {
		if (jobId == null) {
			return false;
		}
		HttpSession session = request.getSession(false);
		return session != null && session.getAttribute(jobId) != null;
	}

	/**
	 * Answers a job endpoint as it answers for a job that does not exist: the
	 * unknown job status and no messages.
	 *
	 * @param noMessages the empty messages the endpoint sends, a list or a map
	 * @return the response
	 */
	private static Response unknownJob(Object noMessages) {
		Map<String, Object> dataReturn = new HashMap<>();
		dataReturn.put("status", PixelJobStatus.UNKNOWN_JOB.getValue());
		dataReturn.put("message", noMessages);
		return WebUtility.getResponseNoCache(dataReturn, 200);
	}

	/*
	 * Legacy code that isn't really used anymore
	 */

	/**
	 * Searches Wikipedia for a term and answers with the top results, each page
	 * title as a productontology.org URL mapped to the page's snippet as plain
	 * text.
	 *
	 * @param searchTerm the term to search for
	 * @param numResults how many results to ask for
	 * @return the results in Wikipedia's order; empty when no term is sent or the
	 *         search fails
	 */
	@GET
	@Path("mediawiki/tags")
	@Produces("application/json")
	public StreamingOutput getMediaWikiTagsForSearchTerm(@QueryParam("searchTerm") String searchTerm,
			@QueryParam("numResults") int numResults) {

		searchTerm = WebUtility.inputSQLSanitizer(searchTerm);

		String MEDAWIKI_ENDPOINT = "https://en.wikipedia.org/w/api.php?action=query&srlimit=" + numResults
				+ "&list=search&format=json&utf8=1&srprop=snippet&srsearch=";
		String PRODUCT_ONTOLOGY_PREFIX = "http://www.productontology.org/id/";
		LinkedTreeMap<String, String> ret = new LinkedTreeMap<>();
		if (searchTerm != null && !searchTerm.isEmpty()) {
			try {
				CloseableHttpClient httpClient = null;
				CloseableHttpResponse response = null;
				try {
					httpClient = HttpClients.createDefault();
					HttpGet http = new HttpGet(MEDAWIKI_ENDPOINT + URLEncoder.encode(searchTerm));
					response = httpClient.execute(http);

					HttpEntity entity = response.getEntity();
					if (entity != null) {
						InputStream is = entity.getContent();
						if (is != null) {
							String resp = EntityUtils.toString(entity);
							Gson gson = new Gson();
							HashMap<String, LinkedTreeMap<String, List<LinkedTreeMap<String, String>>>> k = gson
									.fromJson(resp, HashMap.class);
							List<LinkedTreeMap<String, String>> mapsList = k.get("query").get("search");

							for (LinkedTreeMap<String, String> s : mapsList) {
								ret.put(PRODUCT_ONTOLOGY_PREFIX + s.get("title"), Jsoup.parse(s.get("snippet")).text());
							}
						}
					}
				} catch (ClientProtocolException e) {
					classLogger.error("HTTP client protocol error during remote engine request", e);
				} finally {
					if (httpClient != null) {
						httpClient.close();
					}
					if (response != null) {
						response.close();
					}
				}
			} catch (IOException e) {
				classLogger.error("I/O error during remote engine request", e);
			}
		}

		return WebUtility.getSO(ret);
	}

	/**
	 * Hands the paths under {@code e-{engine}} to an {@link OldEngineResource} for
	 * a database the signed in user can view.
	 *
	 * @param request  the request, whose session holds the signed in user
	 * @param engineId the database id
	 * @return the resource; {@code "Not properly authenticated"} when no user is
	 *         signed in; a 400 error when the database does not exist or the user
	 *         cannot view it
	 */
	@Path("e-{engine}")
	public Object getLocalDatabase(@Context HttpServletRequest request, @PathParam("engine") String engineId)
			throws IOException {
		engineId = WebUtility.inputSanitizer(engineId);

		HttpSession session = request.getSession(false);
		if (session == null) {
			return WebUtility.getSO("Not properly authenticated");
		}
		User user = (User) session.getAttribute(Constants.SESSION_USER);
		if (user == null) {
			return WebUtility.getSO("Not properly authenticated");
		}
		if (!SecurityEngineUtils.userCanViewEngine(user, engineId)) {
			Map<String, String> errorMap = new HashMap<>();
			errorMap.put(Constants.ERROR_MESSAGE,
					"Database " + engineId + " does not exist or user does not have access to database");
			return WebUtility.getResponse(errorMap, 400);
		}

		IDatabaseEngine engine = Utility.getDatabase(engineId);
		OldEngineResource res = new OldEngineResource();
		res.setEngine(engine);
		return res;
	}

	/**
	 * Answers with the engines the signed in user can view.
	 *
	 * @param request the request, whose session holds the signed in user
	 * @return the engines, or {@code "Not properly authenticated"} when no user is
	 *         signed in
	 */
	@GET
	@Path("all")
	@Produces("application/json")
	public StreamingOutput printEngines(@Context HttpServletRequest request) {
		List<Map<String, Object>> engines = null;
		HttpSession session = request.getSession(false);
		if (session == null) {
			return WebUtility.getSO("Not properly authenticated");
		}
		User user = (User) session.getAttribute(Constants.SESSION_USER);
		if (user == null) {
			return WebUtility.getSO("Not properly authenticated");
		}
		engines = SecurityEngineUtils.getUserEngineList(user, null, null, false, null, null, null, null, null);
		return WebUtility.getSO(engines);
	}

	/**
	 * Answers with up to 15 names of insights the signed in user can view that
	 * match the term.
	 *
	 * @param searchString the term to complete
	 * @param request      the request, whose session holds the signed in user
	 * @return the insight names
	 */
	@GET
	@Path("central/context/getAutoCompleteResults")
	@Produces("application/json")
	public StreamingOutput getAutoCompleteResults(@QueryParam("completeTerm") String searchString,
			@Context HttpServletRequest request) {

		searchString = WebUtility.inputSanitizer(searchString);

		HttpSession session = request.getSession(false);
		User user = (User) session.getAttribute(Constants.SESSION_USER);
		List<String> searchResults = SecurityInsightUtils.predictUserInsightSearch(user, searchString, "15", "0");
		return WebUtility.getSO(searchResults);
	}

	/**
	 * Answers with a page of the insights the signed in user can view that match a
	 * search.
	 * <p>
	 * Form fields: {@code searchString}, the text searched for; {@code limit} and
	 * {@code offset}, the page; and {@code filterData} (optional), JSON whose
	 * {@code app_id} list keeps the results to those projects.
	 *
	 * @param form    the form fields
	 * @param request the request, whose session holds the signed in user
	 * @return the matching insights, or an error message when {@code filterData} is
	 *         not valid JSON
	 */
	@POST
	@Path("central/context/getSearchInsightsResults")
	@Produces("application/json")
	public StreamingOutput getSearchInsightsResults(MultivaluedMap<String, String> form,
			@Context HttpServletRequest request) {
		Gson gson = new Gson();

		// text searched in search bar
		String searchString = WebUtility.inputSQLSanitizer(form.getFirst("searchString"));
		// offset for call
		String offset = WebUtility.inputSQLSanitizer(form.getFirst("offset"));
		// offset for call
		String limit = WebUtility.inputSQLSanitizer(form.getFirst("limit"));

		List<String> appIds = null;

		String filterStr = WebUtility.inputSQLSanitizer(form.getFirst("filterData"));
		if (filterStr != null) {
			try {
				Map<String, List<String>> filterMap = gson.fromJson(filterStr, Map.class);
				appIds = filterMap.get("app_id");
			} catch (Exception e) {
				classLogger.error("Failed to parse insight filter JSON", e);
				Map<String, String> errorMap = new HashMap<>();
				errorMap.put(Constants.ERROR_MESSAGE, "Invalid filter map");
				return WebUtility.getSO(errorMap);
			}
		}

		// If security is enabled, remove the engines in the filters that aren't
		// accessible - if none in filters, add all accessible engines to filter
		// list
		// filter insights based on what the user has access to
		HttpSession session = request.getSession(false);
		User user = ((User) session.getAttribute(Constants.SESSION_USER));
		List<Map<String, Object>> queryResults = SecurityInsightUtils.searchUserInsights(user, appIds, searchString,
				false, null, null, limit, offset);

		return WebUtility.getSO(queryResults);
	}

}
