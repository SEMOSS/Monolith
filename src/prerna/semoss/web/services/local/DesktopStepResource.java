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

import java.io.IOException;
import java.util.Map;
import java.util.function.BiFunction;

import jakarta.annotation.security.PermitAll;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.Response;
import prerna.auth.User;
import prerna.engine.impl.model.DesktopCliModelEngine;
import prerna.engine.impl.model.desktop.DesktopClient;
import prerna.engine.impl.model.desktop.DesktopSession;
import prerna.engine.impl.model.desktop.DesktopStepAnswer;
import prerna.engine.impl.model.desktop.DesktopStepRegistry;
import prerna.engine.impl.model.desktop.DesktopParsedAnswer;
import prerna.util.ValueUtils;
import prerna.web.services.util.WebUtility;

/**
 * The model calls that wait for a program on the caller's own computer
 * ({@link DesktopCliModelEngine}). A client that can reach the program polls
 * while work it started is running, takes each waiting step, and sends back
 * what the program writes and then what it answered:
 *
 * <pre>
 * POST /desktop/steps/poll    {"clientId": "c1"}
 *   {"waiting": [{"stepId": "7c1e", "jobId": "3f7a", "program": "claude", "model": "sonnet", "attachments": 0}], "active": []}
 * POST /desktop/steps/start   {"clientId": "c1", "stepId": "7c1e"}
 *   {"stepId": "7c1e", "program": "claude", "model": "sonnet", "systemPrompt": "...", "messages": [{"text": "...", "files": []}],
 *    "stream": true}
 * POST /desktop/steps/progress {"clientId": "c1", "stepId": "7c1e", "from": 0, "text": "Looking"}
 * POST /desktop/steps/progress {"clientId": "c1", "stepId": "7c1e", "from": 7, "text": " it up."}
 * POST /desktop/steps/answer  {"clientId": "c1", "stepId": "7c1e", "text": "...", "promptTokens": 900, "responseTokens": 40}
 * POST /desktop/steps/fail    {"clientId": "c1", "stepId": "7c1e", "message": "The command is not signed in"}
 * </pre>
 * <p>
 * A step for Ollama has the body of its chat call instead, which the client
 * sends to the Ollama on the computer, and the answer names the tools the model
 * called:
 * </p>
 *
 * <pre>
 * POST /desktop/steps/start   {"clientId": "c1", "stepId": "9a40"}
 *   {"stepId": "9a40", "program": "ollama", "model": "gemma4", "chat": {"model": "gemma4", "messages": [...]}, "stream": true}
 * POST /desktop/steps/answer  {"clientId": "c1", "stepId": "9a40", "text": "", "promptTokens": 75, "responseTokens": 15,
 *                              "toolCalls": [{"name": "CountRows", "arguments": {"table": "SALES"}}]}
 * </pre>
 * <p>
 * Every call serves the caller's own session only. The body is JSON or a form.
 * </p>
 */
@Path("/desktop/steps")
@PermitAll
public class DesktopStepResource {

	private static final String CLIENT_ID = "clientId";
	private static final String STEP_ID = "stepId";

	/**
	 * Lists the steps that wait for the caller's computer, and keeps the client
	 * counted as open: a step fails when no client of its session polls. A client
	 * polls every second or two while work it started is running, the time a
	 * program is answering included, and stops when the work ends, as each poll
	 * keeps the session alive.
	 *
	 * @param request the request, with the {@code clientId} the client made up for
	 *                itself
	 * @return the steps to take under {@code waiting}, and the ids of the steps
	 *         this client has under {@code active}; a step that left {@code active}
	 *         without an answer was stopped. A 401 error when no user is signed in
	 *         and a 400 error for a bad body
	 */
	@POST
	@Path("/poll")
	@Produces("application/json")
	public Response poll(@Context HttpServletRequest request) {
		// The lookup is handed over and not run here: respondUnlogged first works out
		// who the caller is, and then runs it for that client
		return respondUnlogged(request, (client, body) -> DesktopStepRegistry.get().poll(client));
	}

	/**
	 * Gives a waiting step to the calling client, which then answers it. No other
	 * open client of the session gets it.
	 *
	 * @param request the request, with the {@code clientId} and the {@code stepId}
	 * @return what to run: the {@code program}, {@code model} and {@code effort},
	 *         the {@code systemPrompt}, the {@code responseSchema} of the answer,
	 *         which is left out when the answer is plain text, and the
	 *         {@code messages} of the conversation, each with its {@code text} and
	 *         its {@code files}, which have a {@code name}, {@code mimeType} and
	 *         base64 {@code data} and are numbered in order across the messages;
	 *         and {@code stream}, which says whether the answer is read while the
	 *         program writes it. A 400 error when the step no longer waits or
	 *         another client has it
	 */
	@POST
	@Path("/start")
	@Produces("application/json")
	public Response start(@Context HttpServletRequest request) {
		// The words say what the person did in the log line of the call
		return ResourceUtility.respond(request, "start a model step on their computer", user -> {
			Map<String, Object> body = readBody(request);
			return DesktopStepRegistry.get().start(readClient(request, user, body), readText(body, STEP_ID));
		});
	}

	/**
	 * Takes the text the program wrote since the client last sent some, so the
	 * person reads the answer while it is written. A client sends it a few times a
	 * second, one request after the other, for a step whose {@code stream} is true.
	 * It is the text {@code /answer} sends whole when the program is done, so a
	 * part that is not sent is only seen later.
	 *
	 * @param request the request, with the {@code clientId}, the {@code stepId},
	 *                the {@code text} as the program wrote it, and {@code from},
	 *                how many characters of the answer were sent before it. A part
	 *                that is sent again counts once
	 * @return {@code success}; a 401 error when no user is signed in, and a 400
	 *         error when the client does not have the step, it no longer waits or
	 *         an earlier part is missing
	 */
	@POST
	@Path("/progress")
	@Produces("application/json")
	public Response progress(@Context HttpServletRequest request) {
		return respondUnlogged(request, (client, body) -> {
			DesktopStepRegistry.get().progress(client, readText(body, STEP_ID), readCount(body, "from"),
					ValueUtils.toStringOrEmpty(body.get("text")));
			return Map.of("success", true);
		});
	}

	/**
	 * Takes the program's answer to a step, which lets the model call go on.
	 *
	 * @param request the request, with the {@code clientId}, the {@code stepId} and
	 *                the {@code text} of the answer; and the tokens the program
	 *                reported: {@code promptTokens} with every token it read, cache
	 *                included, of which {@code cacheReadTokens} and
	 *                {@code cacheCreationTokens}, and {@code responseTokens} with
	 *                every token it wrote, of which {@code thinkingTokens}. Tokens
	 *                left out are estimated. {@code toolCalls} lists the tools a
	 *                program names beside its text, each with its {@code name} and
	 *                {@code arguments}
	 * @return {@code success}; a 400 error when the client does not have the step,
	 *         it no longer waits or a tool call cannot be read
	 */
	@POST
	@Path("/answer")
	@Produces("application/json")
	public Response answer(@Context HttpServletRequest request) {
		return ResourceUtility.respond(request, "answer a model step from their computer", user -> {
			Map<String, Object> body = readBody(request);
			// A count that is left out reads as 0, which the engine replaces by an estimate
			DesktopStepAnswer answer = new DesktopStepAnswer(ValueUtils.toStringOrEmpty(body.get("text")),
					readCount(body, "promptTokens"), readCount(body, "responseTokens"),
					readCount(body, "cacheReadTokens"), readCount(body, "cacheCreationTokens"),
					readCount(body, "thinkingTokens"), DesktopParsedAnswer.parseCalls(body.get("toolCalls")));
			DesktopStepRegistry.get().answer(readClient(request, user, body), readText(body, STEP_ID), answer);
			return Map.of("success", true);
		});
	}

	/**
	 * Ends a step the program could not answer. The model call fails with the
	 * message, which the person sees.
	 *
	 * @param request the request, with the {@code clientId}, the {@code stepId} and
	 *                the {@code message}
	 * @return {@code success}; a 400 error when the client does not have the step
	 *         or it no longer waits
	 */
	@POST
	@Path("/fail")
	@Produces("application/json")
	public Response fail(@Context HttpServletRequest request) {
		return ResourceUtility.respond(request, "report a model step their computer could not answer", user -> {
			Map<String, Object> body = readBody(request);
			DesktopStepRegistry.get().fail(readClient(request, user, body), readText(body, STEP_ID),
					readText(body, "message"));
			return Map.of("success", true);
		});
	}

	/**
	 * Answers a client's call that comes every second or more often.
	 * {@link ResourceUtility#respond} writes a log line for each call, so these are
	 * answered without one.
	 */
	private static Response respondUnlogged(HttpServletRequest request,
			BiFunction<DesktopClient, Map<String, Object>, Object> call) {
		try {
			// The person who is signed in to the session the request's cookie names
			User user = ResourceUtility.getUser(request);
			Map<String, Object> body = readBody(request);
			// Names the client, makes the call for it and writes the result as JSON
			return WebUtility.getResponseNoCache(call.apply(readClient(request, user, body), body), 200);
		} catch (IllegalAccessException e) {
			// Nobody is signed in
			return ResourceUtility.errorResponse(e.getMessage(), 401);
		} catch (IllegalArgumentException e) {
			// The body cannot be read, or the step is not this client's to answer
			return ResourceUtility.errorResponse(e.getMessage(), 400);
		}
	}

	/** Names the calling client: its own id in the caller's session */
	private static DesktopClient readClient(HttpServletRequest request, User user, Map<String, Object> body) {
		// The chat's own requests carry the same session id, which ties this client to
		// the steps of that session
		return new DesktopClient(DesktopSession.of(request.getSession(false).getId(), user), readText(body, CLIENT_ID));
	}

	private static Map<String, Object> readBody(HttpServletRequest request) {
		try {
			return ResourceUtility.parseRequestBody(request);
		} catch (IOException e) {
			throw new IllegalArgumentException("The request body could not be read", e);
		}
	}

	private static String readText(Map<String, Object> body, String key) {
		return ValueUtils.trimToNull(body.get(key));
	}

	/** Reads a count. One that is left out or negative reads as 0 */
	private static int readCount(Map<String, Object> body, String key) {
		Number count = ValueUtils.toNumberOrNull(body.get(key));
		return count == null ? 0 : Math.clamp(count.longValue(), 0, Integer.MAX_VALUE);
	}
}
