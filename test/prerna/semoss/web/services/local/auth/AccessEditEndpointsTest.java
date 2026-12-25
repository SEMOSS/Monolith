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
package prerna.semoss.web.services.local.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.Named;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.invocation.InvocationOnMock;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import jakarta.ws.rs.core.MultivaluedHashMap;
import jakarta.ws.rs.core.MultivaluedMap;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.StreamingOutput;
import prerna.auth.AccessPermissionEnum;
import prerna.auth.AccessToken;
import prerna.auth.AuthProvider;
import prerna.auth.User;
import prerna.auth.access.ModelUsageLimit;
import prerna.auth.utils.AbstractSecurityUtils;
import prerna.auth.utils.AdminSecurityGroupUtils;
import prerna.auth.utils.CatalogAdminSettings;
import prerna.auth.utils.SecurityAdminUtils;
import prerna.auth.utils.SecurityEngineUtils;
import prerna.auth.utils.SecurityGroupEngineUtils;
import prerna.auth.utils.SecurityGroupInsightsUtils;
import prerna.auth.utils.SecurityGroupProjectUtils;
import prerna.auth.utils.SecurityInsightUtils;
import prerna.auth.utils.SecurityModelUsageLimitUtils;
import prerna.auth.utils.SecurityProjectUtils;
import prerna.usertracking.UserAuditTrailUtils;
import prerna.util.Constants;

/**
 * What every endpoint that edits access passes on of the level and the end date
 * it is sent, for people, teams, apps and engines, by an owner and by an admin.
 *
 * <p>
 * Each takes a level, an end date or both. One that is left out is passed on as
 * null, which keeps what the access has, and a blank end date as an empty one,
 * which removes it. An endpoint that edits access belongs in
 * {@link #editEndpoints()}, so it is checked against the same requests as the
 * others.
 * </p>
 */
class AccessEditEndpointsTest {

	/** An end date with an offset, whose + the endpoints must keep */
	private static final String END_DATE = "2030-01-31T23:59:59+05:00";
	private static final String NOTHING_TO_CHANGE = "The change for user bob does not say what to change. "
			+ "Send a permission, an end date or both.";

	/** What a request can send, and what the endpoint reads in it */
	private static final List<SentEdit> EDITS = List.of(
			new SentEdit("an end date alone", null, END_DATE, null, END_DATE),
			new SentEdit("an end date and an empty level", "", END_DATE, null, END_DATE),
			new SentEdit("an end date and a blank level", " ", END_DATE, null, END_DATE),
			new SentEdit("an empty end date alone", null, "", null, ""),
			new SentEdit("a blank end date alone", null, " ", null, ""),
			new SentEdit("a level alone", "EDIT", null, "EDIT", null),
			new SentEdit("a level in another case", " read_only ", null, "READ_ONLY", null),
			new SentEdit("a level and an end date", "READ_ONLY", END_DATE, "READ_ONLY", END_DATE),
			new SentEdit("a level and a blank end date", "EDIT", " ", "EDIT", ""));

	/**
	 * The level and the end date a request sends, each null when it is left out,
	 * and what the endpoint passes on for them.
	 */
	private record SentEdit(String name, String level, String endDate, String savedLevel, String savedEndDate) {
	}

	/** Sends a request with a level and an end date, leaving out the null ones. */
	@FunctionalInterface
	private interface EditRequest {
		Response send(HttpServletRequest request, String level, String endDate) throws Exception;
	}

	/** The arguments an endpoint saves an edit with. */
	@FunctionalInterface
	private interface SavedArguments {
		List<Object> of(User user, SentEdit edit);
	}

	/**
	 * An endpoint that edits access.
	 *
	 * @param savedBy the Semoss method that saves the edit
	 * @param request sends the edit
	 * @param saved   the arguments that method is given
	 */
	private record EditEndpoint(String savedBy, EditRequest request, SavedArguments saved) {
	}

	/** One call to a Semoss method that saves an edit */
	private record SavedEdit(String method, List<Object> arguments) {
	}

	/** The endpoints that edit access, each with what it saves */
	static Stream<Named<EditEndpoint>> editEndpoints() {
		return Stream.of(
				endpoint("project/editProjectUserPermission", "editProjectUserPermission",
						(request, level, endDate) -> new ProjectAuthorizationResource().editProjectUserPermission(
								request,
								form("id", "bob", "type", "NATIVE", "projectId", "p1", "permission", level, "endDate",
										endDate)),
						(user, edit) -> Arrays.asList(user, "bob", "NATIVE", "p1", edit.savedLevel(),
								edit.savedEndDate())),
				endpoint("project/editProjectUserPermissions", "editProjectUserPermissions",
						(request, level, endDate) -> new ProjectAuthorizationResource().editProjectUserPermissions(
								request, form("projectId", "p1", "userpermissions", rows(level), "endDate", endDate)),
						(user, edit) -> Arrays.asList(user, "p1", savedRows(edit), edit.savedEndDate())),
				endpoint("project/setProjectDelegatedPermission", "setProjectDelegatedPermission",
						(request, level, endDate) -> new ProjectAuthorizationResource().setProjectDelegatedPermission(
								request,
								form("projectId", "p1", "granteeEngineId", "app1", "granteeEngineType", "PROJECT",
										"permission", level, "endDate", endDate)),
						(user, edit) -> Arrays.asList(user, "app1", "PROJECT", "p1", edit.savedLevel(),
								edit.savedEndDate())),
				endpoint("engine/editEngineUserPermission", "editEngineUserPermission",
						(request, level, endDate) -> new EngineAuthorizationResource().editEngineUserPermission(request,
								form("id", "bob", "type", "NATIVE", "engineId", "e1", "permission", level, "endDate",
										endDate)),
						(user, edit) -> Arrays.asList(user, "bob", "NATIVE", "e1", edit.savedLevel(),
								edit.savedEndDate())),
				endpoint("engine/editEngineUserPermissions", "editEngineUserPermissions",
						(request, level, endDate) -> new EngineAuthorizationResource().editEngineUserPermissions(
								request, form("engineId", "e1", "userpermissions", engineRows(level, endDate))),
						(user, edit) -> Arrays.asList(user, "e1", savedEngineRows(edit))),
				endpoint("engine/setEngineDelegatedPermission", "setEngineDelegatedPermission",
						(request, level, endDate) -> new EngineAuthorizationResource().setEngineDelegatedPermission(
								request,
								form("engineId", "e1", "granteeEngineId", "app1", "granteeEngineType", "PROJECT",
										"permission", level, "endDate", endDate)),
						(user, edit) -> Arrays.asList(user, "app1", "PROJECT", "e1", edit.savedLevel(),
								edit.savedEndDate())),
				endpoint("insight/editInsightUserPermission", "editInsightUserPermission",
						(request, level, endDate) -> new InsightAuthorizationResource().editInsightUserPermission(
								request,
								form("id", "bob", "type", "NATIVE", "projectId", "p1", "insightId", "i1", "permission",
										level, "endDate", endDate)),
						(user, edit) -> Arrays.asList(user, "bob", "NATIVE", "p1", "i1", edit.savedLevel(),
								edit.savedEndDate())),
				endpoint("insight/editInsightUserPermissions", "editInsightUserPermissions",
						(request, level, endDate) -> new InsightAuthorizationResource().editInsightUserPermissions(
								request,
								form("projectId", "p1", "insightId", "i1", "userpermissions", rows(level), "endDate",
										endDate)),
						(user, edit) -> Arrays.asList(user, "p1", "i1", savedRows(edit), edit.savedEndDate())),
				endpoint("group/project/editGroupProjectPermission", "editProjectGroupPermission",
						(request, level, endDate) -> new GroupProjectAuthorizationResource().editGroupProjectPermission(
								request,
								form("groupId", "g1", "type", "CUSTOM", "projectId", "p1", "permission", level,
										"endDate", endDate)),
						(user, edit) -> Arrays.asList(user, "g1", "CUSTOM", "p1", edit.savedLevel(),
								edit.savedEndDate())),
				endpoint("group/engine/editGroupAppPermission", "editDatabaseGroupPermission",
						(request, level, endDate) -> new GroupEngineAuthorizationResource().editGroupAppPermission(
								request,
								form("groupId", "g1", "type", "CUSTOM", "appId", "e1", "permission", level, "endDate",
										endDate)),
						(user, edit) -> Arrays.asList(user, "g1", "CUSTOM", "e1", edit.savedLevel(),
								edit.savedEndDate())),
				endpoint("group/insight/editGroupInsightPermission", "editInsightGroupPermission",
						(request, level, endDate) -> new GroupInsightAuthorizationResource().editGroupInsightPermission(
								request,
								form("groupId", "g1", "type", "CUSTOM", "projectId", "p1", "insightId", "i1",
										"permission", level, "endDate", endDate)),
						(user, edit) -> Arrays.asList(user, "g1", "CUSTOM", "p1", "i1", edit.savedLevel(),
								edit.savedEndDate())),
				endpoint("admin/project/editProjectUserPermission", "editProjectUserPermission",
						(request, level, endDate) -> new AdminProjectAuthorizationResource().editProjectUserPermission(
								request,
								form("id", "bob", "type", "NATIVE", "projectId", "p1", "permission", level, "endDate",
										endDate)),
						(user, edit) -> Arrays.asList("bob", "NATIVE", "p1", edit.savedLevel(), user,
								edit.savedEndDate())),
				endpoint("admin/project/editProjectUserPermissions", "editProjectUserPermissions",
						(request, level, endDate) -> new AdminProjectAuthorizationResource().editProjectUserPermissions(
								request, form("projectId", "p1", "userpermissions", rows(level), "endDate", endDate)),
						(user, edit) -> Arrays.asList("p1", savedRows(edit), user, edit.savedEndDate())),
				endpoint("admin/project/setProjectDelegatedPermission", "setProjectDelegatedPermission",
						(request, level, endDate) -> new AdminProjectAuthorizationResource()
								.setProjectDelegatedPermission(request,
										form("projectId", "p1", "granteeEngineId", "app1", "granteeEngineType",
												"PROJECT", "permission", level, "endDate", endDate)),
						(user, edit) -> Arrays.asList("app1", "PROJECT", "p1", edit.savedLevel(), user,
								edit.savedEndDate())),
				endpoint("admin/engine/editEngineUserPermission", "editEngineUserPermission",
						(request, level, endDate) -> new AdminEngineAuthorizationResource().editEngineUserPermission(
								request,
								form("id", "bob", "type", "NATIVE", "engineId", "e1", "permission", level, "endDate",
										endDate)),
						(user, edit) -> Arrays.asList("bob", "NATIVE", "e1", edit.savedLevel(), user,
								edit.savedEndDate())),
				endpoint("admin/engine/editEngineUserPermissions", "editEngineUserPermissions",
						(request, level, endDate) -> new AdminEngineAuthorizationResource().editEngineUserPermissions(
								request, form("engineId", "e1", "userpermissions", engineRows(level, endDate))),
						(user, edit) -> Arrays.asList("e1", savedEngineRows(edit), user)),
				endpoint("admin/engine/setEngineDelegatedPermission", "setEngineDelegatedPermission",
						(request, level, endDate) -> new AdminEngineAuthorizationResource()
								.setEngineDelegatedPermission(request,
										form("engineId", "e1", "granteeEngineId", "app1", "granteeEngineType",
												"PROJECT", "permission", level, "endDate", endDate)),
						(user, edit) -> Arrays.asList("app1", "PROJECT", "e1", edit.savedLevel(), user,
								edit.savedEndDate())),
				endpoint("admin/insight/editInsightUserPermission", "editInsightUserPermission",
						(request, level, endDate) -> new AdminInsightAuthorizationResource().editInsightUserPermission(
								request,
								form("id", "bob", "type", "NATIVE", "projectId", "p1", "insightId", "i1", "permission",
										level, "endDate", endDate)),
						(user, edit) -> Arrays.asList("bob", "NATIVE", "p1", "i1", edit.savedLevel(), user,
								edit.savedEndDate())),
				endpoint("admin/insight/editInsightUserPermissions", "editInsightUserPermissions",
						(request, level, endDate) -> new AdminInsightAuthorizationResource().editInsightUserPermissions(
								request,
								form("projectId", "p1", "insightId", "i1", "userpermissions", rows(level), "endDate",
										endDate)),
						(user, edit) -> Arrays.asList("p1", "i1", savedRows(edit), user, edit.savedEndDate())),
				endpoint("admin/group/editGroupProjectPermission", "editGroupProjectPermission",
						(request, level, endDate) -> new AdminGroupAuthorizationResource()
								.editGroupProjectPermission(withParameters(request, "groupId", "g1", "type", "CUSTOM",
										"projectId", "p1", "permission", levelNumber(level), "endDate", endDate)),
						(user, edit) -> Arrays.asList(user, "g1", "CUSTOM", "p1", savedLevelId(edit),
								edit.savedEndDate())),
				endpoint("admin/group/editGroupEnginePermission", "editGroupEnginePermission",
						(request, level, endDate) -> new AdminGroupAuthorizationResource()
								.editGroupEnginePermission(withParameters(request, "groupId", "g1", "type", "CUSTOM",
										"engineId", "e1", "permission", levelNumber(level), "endDate", endDate)),
						(user, edit) -> Arrays.asList(user, "g1", "CUSTOM", "e1", savedLevelId(edit),
								edit.savedEndDate())));
	}

	@ParameterizedTest
	@MethodSource("editEndpoints")
	void anEditPassesOnWhatItIsSentAndNullForWhatIsLeftOut(EditEndpoint endpoint) throws Exception {
		for (SentEdit edit : EDITS) {
			try (Fixture f = new Fixture()) {
				Response response = endpoint.request().send(f.request, edit.level(), edit.endDate());

				assertEquals(200, response.getStatus(), edit.name());
				assertEquals(List.of(new SavedEdit(endpoint.savedBy(), endpoint.saved().of(f.user, edit))), f.saved,
						edit.name());
			}
		}
	}

	@ParameterizedTest
	@MethodSource("editEndpoints")
	void anEditThatSendsNothingIsAnsweredWith400AndTheReason(EditEndpoint endpoint) throws Exception {
		SentEdit nothing = new SentEdit("nothing", null, null, null, null);
		try (Fixture f = new Fixture()) {
			f.refusal = new IllegalArgumentException(NOTHING_TO_CHANGE);

			Response response = endpoint.request().send(f.request, null, null);

			// Semoss refuses it, so the endpoint only passes it on as it is
			assertEquals(List.of(new SavedEdit(endpoint.savedBy(), endpoint.saved().of(f.user, nothing))), f.saved);
			assertEquals(400, response.getStatus());
			assertEquals(NOTHING_TO_CHANGE, errorOf(response));
		}
	}

	@ParameterizedTest
	@MethodSource("editEndpoints")
	void anEditWithAnUnknownLevelIsRefusedEvenBesideAnEndDate(EditEndpoint endpoint) throws Exception {
		try (Fixture f = new Fixture()) {
			Response response = endpoint.request().send(f.request, "7", END_DATE);

			assertEquals(400, response.getStatus());
			assertTrue(errorOf(response).startsWith("The permission must be "), errorOf(response));
			assertTrue(errorOf(response).endsWith("Received value = 7"), errorOf(response));
			assertEquals(List.of(), f.saved);
		}
	}

	/** The endpoints that edit access to a model, with the usage limit alone */
	static Stream<Named<EditRequest>> usageLimitEdits() {
		String[] person = { "id", "bob", "type", "NATIVE", "engineId", "e1", "usageLimit", "{}" };
		String[] app = { "engineId", "e1", "granteeEngineId", "app1", "granteeEngineType", "PROJECT", "usageLimit",
				"{}" };
		return Stream.of(
				Named.<EditRequest>of("engine/editEngineUserPermission",
						(request, level, endDate) -> new EngineAuthorizationResource().editEngineUserPermission(request,
								form(person))),
				Named.<EditRequest>of("engine/setEngineDelegatedPermission",
						(request, level, endDate) -> new EngineAuthorizationResource()
								.setEngineDelegatedPermission(request, form(app))),
				Named.<EditRequest>of("admin/engine/editEngineUserPermission",
						(request, level, endDate) -> new AdminEngineAuthorizationResource()
								.editEngineUserPermission(request, form(person))),
				Named.<EditRequest>of("admin/engine/setEngineDelegatedPermission",
						(request, level, endDate) -> new AdminEngineAuthorizationResource()
								.setEngineDelegatedPermission(request, form(app))));
	}

	@ParameterizedTest
	@MethodSource("usageLimitEdits")
	void aUsageLimitIsPassedOnAloneWithNoLevelAndNoEndDate(EditRequest edit) throws Exception {
		ModelUsageLimit limit = new ModelUsageLimit();
		try (Fixture f = new Fixture()) {
			f.limits.when(() -> SecurityModelUsageLimitUtils.readJson("{}")).thenReturn(limit);

			assertEquals(200, edit.send(f.request, null, null).getStatus());

			assertEquals(1, f.saved.size());
			List<Object> arguments = f.saved.get(0).arguments();
			assertEquals(limit, arguments.get(arguments.size() - 1));
			// the level and the end date
			assertEquals(2, arguments.stream().filter(argument -> argument == null).count());
		}
	}

	private static Named<EditEndpoint> endpoint(String path, String savedBy, EditRequest request,
			SavedArguments saved) {
		return Named.of(path, new EditEndpoint(savedBy, request, saved));
	}

	/** Makes a form, leaving out each field whose value is null. */
	private static MultivaluedMap<String, String> form(String... pairs) {
		MultivaluedMap<String, String> form = new MultivaluedHashMap<>();
		for (int i = 0; i < pairs.length; i += 2) {
			if (pairs[i + 1] != null) {
				form.putSingle(pairs[i], pairs[i + 1]);
			}
		}
		return form;
	}

	private static HttpServletRequest withParameters(HttpServletRequest request, String... pairs) {
		for (int i = 0; i < pairs.length; i += 2) {
			when(request.getParameter(pairs[i])).thenReturn(pairs[i + 1]);
		}
		return request;
	}

	/** Writes the list a bulk request sends, with a level only when one is sent. */
	private static String rows(String level) {
		return new Gson().toJson(List.of(row(level)));
	}

	/**
	 * Writes the list a bulk engine request sends, whose rows have the end date.
	 */
	private static String engineRows(String level, String endDate) {
		return new Gson().toJson(List.of(engineRow(level, endDate)));
	}

	private static Map<String, Object> row(String level) {
		Map<String, Object> row = new LinkedHashMap<>(Map.of("userid", "bob", "type", "NATIVE"));
		if (level != null) {
			row.put("permission", level);
		}
		return row;
	}

	private static Map<String, Object> engineRow(String level, String endDate) {
		Map<String, Object> row = row(level);
		if (endDate != null) {
			row.put("endDate", endDate);
		}
		return row;
	}

	/**
	 * The rows Semoss is given: a level under its name, and a missing or blank one
	 * as it was sent, which Semoss reads as none.
	 */
	private static List<Map<String, Object>> savedRows(SentEdit edit) {
		return List.of(row(edit.savedLevel() == null ? edit.level() : edit.savedLevel()));
	}

	private static List<Map<String, Object>> savedEngineRows(SentEdit edit) {
		return List.of(engineRow(edit.savedLevel() == null ? edit.level() : edit.savedLevel(), edit.endDate()));
	}

	/**
	 * A level as the admin team endpoints take it: its number, or what is sent when
	 * it is missing, blank or not a level.
	 */
	private static String levelNumber(String level) {
		if (level == null || level.isBlank() || level.equals("7")) {
			return level;
		}
		return " " + AccessPermissionEnum.valueOf(AccessPermissionEnum.requireValidLevelName(level)).getId() + " ";
	}

	private static Integer savedLevelId(SentEdit edit) {
		return edit.savedLevel() == null ? null : AccessPermissionEnum.valueOf(edit.savedLevel()).getId();
	}

	private static String errorOf(Response response) throws IOException {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		((StreamingOutput) response.getEntity()).write(out);
		JsonObject body = JsonParser.parseString(out.toString(StandardCharsets.UTF_8)).getAsJsonObject();
		return body.get(Constants.ERROR_MESSAGE).getAsString();
	}

	/**
	 * A signed in admin and the Semoss calls the endpoints make, mocked for one
	 * request. The calls that save an edit are kept, and refused when a refusal is
	 * set.
	 */
	private static final class Fixture implements AutoCloseable {

		private final List<SavedEdit> saved = new ArrayList<>();
		private RuntimeException refusal;

		private final User user = new User();
		private final HttpServletRequest request = Mockito.mock(HttpServletRequest.class);
		private final List<MockedStatic<?>> mocks = new ArrayList<>();
		private final MockedStatic<SecurityModelUsageLimitUtils> limits = mock(SecurityModelUsageLimitUtils.class);

		private Fixture() {
			AccessToken token = new AccessToken();
			token.setProvider(AuthProvider.NATIVE);
			token.setId("alice");
			user.setAccessToken(token);
			HttpSession session = Mockito.mock(HttpSession.class);
			when(session.getAttribute(Constants.SESSION_USER)).thenReturn(user);
			when(request.getSession(false)).thenReturn(session);
			when(request.getMethod()).thenReturn("POST");
			when(request.getRequestURI()).thenReturn("/Monolith/api/auth");

			// WebUtility.getResponse records every error response through
			// UserAuditTrailUtils, which is mocked so the refusals here record nothing
			mock(UserAuditTrailUtils.class);
			mock(AbstractSecurityUtils.class);
			mock(CatalogAdminSettings.class).when(() -> CatalogAdminSettings.adminOnlyForProject(anyString(), any()))
					.thenReturn(false);
			for (Class<?> utils : List.of(SecurityProjectUtils.class, SecurityEngineUtils.class,
					SecurityInsightUtils.class, SecurityGroupProjectUtils.class, SecurityGroupEngineUtils.class,
					SecurityGroupInsightsUtils.class)) {
				mock(utils);
			}
			SecurityAdminUtils adminUtils = Mockito.mock(SecurityAdminUtils.class, this::answer);
			AdminSecurityGroupUtils adminGroupUtils = Mockito.mock(AdminSecurityGroupUtils.class, this::answer);
			MockedStatic<SecurityAdminUtils> admin = mock(SecurityAdminUtils.class);
			admin.when(() -> SecurityAdminUtils.getInstance(user)).thenReturn(adminUtils);
			admin.when(() -> SecurityAdminUtils.userIsAdmin(user)).thenReturn(true);
			mock(AdminSecurityGroupUtils.class).when(() -> AdminSecurityGroupUtils.getInstance(user))
					.thenReturn(adminGroupUtils);
		}

		private <T> MockedStatic<T> mock(Class<T> type) {
			MockedStatic<T> mocked = Mockito.mockStatic(type, this::answer);
			mocks.add(mocked);
			return mocked;
		}

		/** Keeps a call that saves an edit, and answers any other with a default. */
		private Object answer(InvocationOnMock call) throws Throwable {
			String method = call.getMethod().getName();
			if (!method.startsWith("edit") && !method.startsWith("set")) {
				return Mockito.RETURNS_DEFAULTS.answer(call);
			}
			saved.add(new SavedEdit(method, Arrays.asList(call.getArguments())));
			if (refusal != null) {
				throw refusal;
			}
			return null;
		}

		@Override
		public void close() {
			for (int i = mocks.size() - 1; i >= 0; i--) {
				mocks.get(i).close();
			}
		}
	}
}
