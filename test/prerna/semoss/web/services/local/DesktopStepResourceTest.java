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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.StringReader;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.StreamingOutput;
import prerna.auth.AccessToken;
import prerna.auth.AuthProvider;
import prerna.auth.User;
import prerna.engine.impl.model.desktop.DesktopProgram;
import prerna.engine.impl.model.desktop.DesktopMessage;
import prerna.engine.impl.model.desktop.DesktopSession;
import prerna.engine.impl.model.desktop.DesktopStepAnswer;
import prerna.engine.impl.model.desktop.DesktopStepRegistry;
import prerna.engine.impl.model.desktop.DesktopParsedAnswer;
import prerna.engine.impl.model.desktop.DesktopStepRequest;
import prerna.util.Constants;

/**
 * The endpoints a client answers model calls through: what each returns, and
 * that a session reaches only its own steps.
 */
@Timeout(value = 20, unit = TimeUnit.SECONDS)
class DesktopStepResourceTest {

	private static final Type MAP_TYPE = new TypeToken<Map<String, Object>>() {
	}.getType();

	private final DesktopStepResource resource = new DesktopStepResource();
	private final String sessionId = UUID.randomUUID().toString();
	private final CompletableFuture<DesktopStepAnswer> call = new CompletableFuture<>();
	/** The reply as the call reads it while it is written */
	private final List<String> parts = new CopyOnWriteArrayList<>();
	private Thread caller;

	@AfterEach
	void stopTheCall() throws InterruptedException {
		if (this.caller != null) {
			this.caller.interrupt();
			this.caller.join();
		}
	}

	@Test
	void aStepIsPolledStartedAndAnswered() throws Exception {
		String stepId = startCall();

		Response started = this.resource.start(request(Map.of("clientId", "c1", "stepId", stepId)));
		assertEquals(200, started.getStatus());
		Map<String, Object> step = json(started);
		assertEquals("claude", step.get("program"));
		assertEquals("rules", step.get("systemPrompt"));
		assertEquals(List.of(Map.of("text", "What is 2 + 2?", "files", List.of())), step.get("messages"));
		assertFalse(step.containsKey("responseSchema"));
		assertEquals(true, step.get("stream"));
		assertEquals(List.of(stepId), json(this.resource.poll(request(Map.of("clientId", "c1")))).get("active"));

		Response answered = this.resource.answer(request(Map.of("clientId", "c1", "stepId", stepId, "text", "4",
				"promptTokens", 100, "responseTokens", 5, "cacheReadTokens", 80, "thinkingTokens", -1)));

		assertEquals(200, answered.getStatus());
		assertEquals(new DesktopStepAnswer("4", 100, 5, 80, 0, 0), this.call.get());
	}

	@Test
	void theToolsAProgramNamesAreInTheAnswer() throws Exception {
		String stepId = startCall();
		this.resource.start(request(Map.of("clientId", "c1", "stepId", stepId)));
		Map<String, Object> answer = Map.of("clientId", "c1", "stepId", stepId, "text", "");
		Map<String, Object> unreadable = new HashMap<>(answer);
		unreadable.put("toolCalls", List.of(Map.of("arguments", Map.of())));
		assertEquals(400, this.resource.answer(request(unreadable)).getStatus());

		Map<String, Object> readable = new HashMap<>(answer);
		readable.put("toolCalls", List.of(Map.of("name", "ReadTable", "arguments", Map.of("rows", 5))));
		assertEquals(200, this.resource.answer(request(readable)).getStatus());

		assertEquals(List.of(new DesktopParsedAnswer.ToolCall("ReadTable", Map.of("rows", 5L))),
				this.call.get().calls());
	}

	@Test
	void theAnswerIsReadWhileTheProgramWritesIt() throws Exception {
		String stepId = startCall();
		this.resource.start(request(Map.of("clientId", "c1", "stepId", stepId)));

		assertEquals(200, progress(stepId, 0, "It is ").getStatus());
		assertEquals(200, progress(stepId, 6, " 4").getStatus());
		assertEquals(400, progress(stepId, 20, "!").getStatus());

		// the spaces at the ends of a part belong to the reply
		assertEquals(List.of("It is ", " 4"), this.parts);
	}

	@Test
	void aFailedStepFailsTheCallWithItsMessage() throws Exception {
		String stepId = startCall();
		this.resource.start(request(Map.of("clientId", "c1", "stepId", stepId)));

		assertEquals(200, this.resource
				.fail(request(Map.of("clientId", "c1", "stepId", stepId, "message", "not signed in"))).getStatus());

		assertEquals("The claude command on your computer could not answer: not signed in",
				assertThrows(ExecutionException.class, this.call::get).getCause().getMessage());
	}

	@Test
	void anotherSessionOfTheSamePersonDoesNotReachTheStep() throws Exception {
		String stepId = startCall();

		assertEquals(List.of(),
				json(this.resource.poll(request("another-session", user(), Map.of("clientId", "c1")))).get("waiting"));
		assertEquals(400, this.resource
				.start(request("another-session", user(), Map.of("clientId", "c1", "stepId", stepId))).getStatus());
	}

	@Test
	void aClientAnswersOnlyAStepItStarted() throws Exception {
		String stepId = startCall();

		assertEquals(400,
				this.resource.answer(request(Map.of("clientId", "c1", "stepId", stepId, "text", "4"))).getStatus());
	}

	@Test
	void everyEndpointNeedsASignedInUserAndAClientId() throws Exception {
		for (Function<HttpServletRequest, Response> endpoint : List.<Function<HttpServletRequest, Response>>of(
				this.resource::poll, this.resource::start, this.resource::progress, this.resource::answer,
				this.resource::fail)) {
			assertEquals(401, endpoint.apply(mock(HttpServletRequest.class)).getStatus());
			assertEquals(401, endpoint.apply(request(this.sessionId, null, Map.of("clientId", "c1"))).getStatus());
			assertEquals(400, endpoint.apply(request(Map.of("stepId", "s1"))).getStatus());
		}
	}

	/**
	 * Makes a model call on a thread of its own and polls until the client sees it
	 */
	private String startCall() throws Exception {
		DesktopStepRequest asked = new DesktopStepRequest(DesktopProgram.CLAUDE, "sonnet", null, "rules",
				List.of(DesktopMessage.of("What is 2 + 2?")), null);
		this.caller = Thread.ofVirtual().start(() -> {
			try {
				this.call.complete(DesktopStepRegistry.get().waitForAnswer(DesktopSession.of(this.sessionId, user()),
						"job-1", asked, this.parts::add));
			} catch (InterruptedException | RuntimeException e) {
				this.call.completeExceptionally(e);
			}
		});
		while (true) {
			List<?> waiting = (List<?>) json(this.resource.poll(request(Map.of("clientId", "c1")))).get("waiting");
			if (!waiting.isEmpty()) {
				return (String) ((Map<?, ?>) waiting.get(0)).get("stepId");
			}
			Thread.sleep(2);
		}
	}

	private Response progress(String stepId, int from, String text) throws IOException {
		return this.resource.progress(request(Map.of("clientId", "c1", "stepId", stepId, "from", from, "text", text)));
	}

	private HttpServletRequest request(Map<String, Object> body) throws IOException {
		return request(this.sessionId, user(), body);
	}

	private static HttpServletRequest request(String sessionId, User user, Map<String, Object> body)
			throws IOException {
		HttpSession session = mock(HttpSession.class);
		when(session.getId()).thenReturn(sessionId);
		when(session.getAttribute(Constants.SESSION_USER)).thenReturn(user);
		HttpServletRequest request = mock(HttpServletRequest.class);
		when(request.getSession(false)).thenReturn(session);
		when(request.getMethod()).thenReturn("POST");
		when(request.getContentType()).thenReturn("application/json");
		when(request.getReader()).thenReturn(new BufferedReader(new StringReader(new Gson().toJson(body))));
		return request;
	}

	private static Map<String, Object> json(Response response) throws IOException {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		((StreamingOutput) response.getEntity()).write(out);
		return new Gson().fromJson(out.toString(StandardCharsets.UTF_8), MAP_TYPE);
	}

	private static User user() {
		AccessToken token = new AccessToken();
		token.setProvider(AuthProvider.NATIVE);
		token.setId("jdoe");
		User user = new User();
		user.setAccessToken(token);
		return user;
	}
}
