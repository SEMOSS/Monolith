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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.when;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import com.google.gson.Gson;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import jakarta.ws.rs.core.MultivaluedHashMap;
import jakarta.ws.rs.core.MultivaluedMap;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.StreamingOutput;
import prerna.auth.AccessToken;
import prerna.auth.AuthProvider;
import prerna.auth.User;
import prerna.auth.access.ModelUsageLimit;
import prerna.auth.utils.CatalogAdminSettings;
import prerna.auth.utils.CatalogAdminSettings.Operation;
import prerna.auth.utils.SecurityAdminUtils;
import prerna.auth.utils.SecurityCatalogDependencyUtils;
import prerna.auth.utils.SecurityModelUsageLimitUtils;
import prerna.auth.utils.UserCatalogDependencyAccess;
import prerna.usertracking.UserAuditTrailUtils;
import prerna.util.Constants;

class CatalogDependencyAuthorizationResourceTest {

	private static final String ADMINS_ONLY = "This functionality is limited to only admins";

	private final CatalogDependencyAuthorizationResource resource = new CatalogDependencyAuthorizationResource();

	@Test
	void checksTheAccessToTheDependenciesOfAnItemTheUserCanView() throws Exception {
		User user = signedIn("alice");
		Map<String, Object> check = Map.of("ready", false, "missing", List.of(Map.of("id", "m1")), "delegated",
				List.of());
		try (Statics statics = new Statics()) {
			statics.catalog.when(() -> SecurityCatalogDependencyUtils.resolveCatalogTypeForViewer(user, "p1"))
					.thenReturn("CODE");
			statics.access.when(() -> UserCatalogDependencyAccess.check(user, "p1", "CODE")).thenReturn(check);

			Response response = resource.getCatalogDependencyAccess(requestFor(user), "p1");

			assertEquals(200, response.getStatus());
			assertEquals(check, body(response));
		}
	}

	@Test
	void refusesTheAccessCheckOfAnItemTheUserCannotViewWith403() throws Exception {
		User user = signedIn("mallory");
		String refusal = "Engine or project p1 does not exist or user does not have access to view it";
		try (Statics statics = new Statics()) {
			statics.catalog.when(() -> SecurityCatalogDependencyUtils.resolveCatalogTypeForViewer(user, "p1"))
					.thenThrow(new IllegalArgumentException(refusal));

			Response response = resource.getCatalogDependencyAccess(requestFor(user), "p1");

			assertEquals(403, response.getStatus());
			assertEquals(refusal, errorOf(response));
			statics.access.verifyNoInteractions();
		}
	}

	@ParameterizedTest
	@NullSource
	@ValueSource(strings = { "", " " })
	void refusesAnAccessCheckWithoutAnIdWith400(String catalogId) throws Exception {
		User user = signedIn("alice");
		try (Statics statics = new Statics()) {
			Response response = resource.getCatalogDependencyAccess(requestFor(user), catalogId);

			assertEquals(400, response.getStatus());
			assertEquals("A catalog id is required", errorOf(response));
			statics.catalog.verify(() -> SecurityCatalogDependencyUtils.resolveCatalogTypeForViewer(any(), any()),
					never());
			statics.access.verifyNoInteractions();
		}
	}

	@Test
	void answers401WithoutASignedInUser() throws Exception {
		try (Statics statics = new Statics()) {
			Response response = resource.getCatalogDependencyAccess(signedOut(), "p1");

			assertEquals(401, response.getStatus());
			assertEquals("User session is invalid", errorOf(response));
			statics.access.verifyNoInteractions();
		}
	}

	@Test
	void refusesToPropagateTheAccessOfAnItemTheUserCannotEdit() throws Exception {
		User user = signedIn("mallory");
		try (Statics statics = new Statics()) {
			String refusal = "Engine or project p1 does not exist or user does not have access to edit it";
			statics.catalog.when(() -> SecurityCatalogDependencyUtils.resolveCatalogTypeForEditor(user, "p1"))
					.thenThrow(new IllegalArgumentException(refusal));

			Response one = resource.propagateCatalogDependencyPermission(requestFor(user),
					form("id", "bob", "type", "NATIVE", "catalogId", "p1", "permission", "OWNER"));
			Response many = resource.propagateCatalogDependencyPermissions(requestFor(user), form("catalogId", "p1",
					"userpermissions", "[{\"userid\":\"bob\",\"type\":\"NATIVE\",\"permission\":\"OWNER\"}]"));

			for (Response response : List.of(one, many)) {
				assertEquals(403, response.getStatus());
				assertEquals(refusal, errorOf(response));
			}
			statics.catalog.verify(() -> SecurityCatalogDependencyUtils.giveAccessToDependencies(any(), any(), any(),
					any(), any(), any()), never());
		}
	}

	@ParameterizedTest
	@ValueSource(strings = { "CODE", "MODEL" })
	void keepsPropagationToAdminsWhenTheItemSaysSo(String catalogType) throws Exception {
		User user = signedIn("alice");
		try (Statics statics = new Statics()) {
			statics.catalog.when(() -> SecurityCatalogDependencyUtils.resolveCatalogTypeForEditor(user, "c1"))
					.thenReturn(catalogType);
			// Both settings keep adds to admins, so a CODE app is refused by the
			// project setting and a MODEL by the engine setting
			statics.settings.when(() -> CatalogAdminSettings.adminOnlyForProject("c1", Operation.ADD_ACCESS))
					.thenReturn(true);
			statics.settings.when(() -> CatalogAdminSettings.adminOnlyForEngine("c1", Operation.ADD_ACCESS))
					.thenReturn(true);

			List<Response> responses = List.of(
					resource.propagateCatalogDependencyPermission(requestFor(user),
							form("id", "bob", "type", "NATIVE", "catalogId", "c1", "permission", "EDIT")),
					resource.propagateCatalogDependencyPermissions(requestFor(user),
							form("catalogId", "c1", "userpermissions", "[]")));

			for (Response response : responses) {
				assertEquals(403, response.getStatus());
				assertEquals(ADMINS_ONLY, errorOf(response));
			}
			statics.catalog.verify(() -> SecurityCatalogDependencyUtils.giveAccessToDependencies(any(), any(), any(),
					any(), any(), any()), never());
		}
	}

	@Test
	void letsAnAdminPropagateWhenOnlyAdminsCanAddPeople() throws Exception {
		User user = signedIn("root");
		try (Statics statics = new Statics()) {
			statics.settings.when(() -> CatalogAdminSettings.adminOnlyForProject("p1", Operation.ADD_ACCESS))
					.thenReturn(true);
			statics.admin.when(() -> SecurityAdminUtils.userIsAdmin(user)).thenReturn(true);

			Response response = resource.propagateCatalogDependencyPermission(requestFor(user),
					form("id", "bob", "type", "NATIVE", "catalogId", "p1", "permission", "EDIT"));

			assertEquals(200, response.getStatus());
			statics.catalog.verify(() -> SecurityCatalogDependencyUtils.giveAccessToDependencies(user, "p1", "bob",
					"NATIVE", "EDIT", null));
		}
	}

	@ParameterizedTest
	@ValueSource(strings = { "OWNR", "7", "" })
	void refusesAnUnknownLevelWithoutPropagatingAnyRow(String level) throws Exception {
		User user = signedIn("alice");
		String rows = "[{\"userid\":\"bob\",\"type\":\"NATIVE\",\"permission\":\"EDIT\"},"
				+ "{\"userid\":\"carol\",\"type\":\"NATIVE\",\"permission\":\"" + level + "\"}]";
		try (Statics statics = new Statics()) {
			List<Response> responses = List.of(
					resource.propagateCatalogDependencyPermission(requestFor(user),
							form("id", "bob", "type", "NATIVE", "catalogId", "p1", "permission", level)),
					resource.propagateCatalogDependencyPermissions(requestFor(user),
							form("catalogId", "p1", "userpermissions", rows)));

			for (Response response : responses) {
				assertEquals(400, response.getStatus());
				assertEquals("The permission must be OWNER, EDIT or READ_ONLY. Received value = " + level,
						errorOf(response));
			}
			statics.catalog.verify(() -> SecurityCatalogDependencyUtils.giveAccessToDependencies(any(), any(), any(),
					any(), any(), any()), never());
		}
	}

	@Test
	void propagatesAccessToTheItemsDependenciesWithTheLoginType() throws Exception {
		User user = signedIn("alice");
		Map<String, Object> outcome = Map.of("accessGranted", List.of("m1"));
		try (Statics statics = new Statics()) {
			statics.catalog.when(() -> SecurityCatalogDependencyUtils.giveAccessToDependencies(user, "p1", "bob",
					"NATIVE", "READ_ONLY", "2027-01-01T00:00:00+05:00")).thenReturn(outcome);

			Response response = resource.propagateCatalogDependencyPermission(requestFor(user),
					form("id", "bob", "type", "NATIVE", "catalogId", "p1", "permission", "READ_ONLY", "endDate",
							"2027-01-01T00:00:00+05:00"));

			assertEquals(200, response.getStatus());
			assertEquals(Map.of("accessGranted", List.of("m1")), body(response));
			statics.limits.verifyNoInteractions();
		}
	}

	@Test
	void propagatesTheUsageLimitItIsSent() throws Exception {
		User user = signedIn("alice");
		ModelUsageLimit limit = new ModelUsageLimit();
		try (Statics statics = new Statics()) {
			statics.limits.when(() -> SecurityModelUsageLimitUtils.readJson("{}")).thenReturn(limit);

			Response response = resource.propagateCatalogDependencyPermission(requestFor(user), form("id", "bob",
					"type", "NATIVE", "catalogId", "p1", "permission", "READ_ONLY", "usageLimit", "{}"));

			assertEquals(200, response.getStatus());
			statics.catalog.verify(() -> SecurityCatalogDependencyUtils.giveAccessToDependencies(user, "p1", "bob",
					"NATIVE", "READ_ONLY", null, limit));
		}
	}

	@Test
	void propagatesEveryRowWithItsOwnLimitAndKeepsLimitsForRowsWithout() throws Exception {
		User user = signedIn("alice");
		ModelUsageLimit limit = new ModelUsageLimit();
		String rows = "[{\"userid\":\"bob\",\"type\":\"NATIVE\",\"permission\":\"EDIT\",\"usageLimit\":{\"unlimited\":true}},"
				+ "{\"userid\":\"carol\",\"type\":\"LDAP\",\"permission\":\"READ_ONLY\"}]";
		try (Statics statics = new Statics()) {
			statics.limits.when(() -> SecurityModelUsageLimitUtils.readJson("{\"unlimited\":true}")).thenReturn(limit);
			statics.catalog.when(() -> SecurityCatalogDependencyUtils.giveAccessToDependencies(user, "p1", "bob",
					"NATIVE", "EDIT", null, limit)).thenReturn(Map.of("accessGranted", List.of("m1")));
			statics.catalog.when(() -> SecurityCatalogDependencyUtils.giveAccessToDependencies(user, "p1", "carol",
					"LDAP", "READ_ONLY", null)).thenReturn(Map.of("newRequestAdded", List.of("m1")));

			Response response = resource.propagateCatalogDependencyPermissions(requestFor(user),
					form("catalogId", "p1", "userpermissions", rows));

			assertEquals(200, response.getStatus());
			Map<?, ?> payload = (Map<?, ?>) body(response);
			assertEquals(true, payload.get("success"));
			assertEquals(Map.of("bob", Map.of("accessGranted", List.of("m1")), "carol",
					Map.of("newRequestAdded", List.of("m1"))), payload.get("users"));
		}
	}

	@Test
	void readsARowLimitSentAsJsonText() throws Exception {
		User user = signedIn("alice");
		ModelUsageLimit limit = new ModelUsageLimit();
		String rows = "[{\"userid\":\"bob\",\"type\":\"NATIVE\",\"permission\":\"EDIT\",\"usageLimit\":\"{}\"}]";
		try (Statics statics = new Statics()) {
			statics.limits.when(() -> SecurityModelUsageLimitUtils.readJson("{}")).thenReturn(limit);

			resource.propagateCatalogDependencyPermissions(requestFor(user),
					form("catalogId", "p1", "userpermissions", rows));

			statics.catalog.verify(() -> SecurityCatalogDependencyUtils.giveAccessToDependencies(user, "p1", "bob",
					"NATIVE", "EDIT", null, limit));
		}
	}

	@Test
	void refusesAnUnreadableRowLimitWith400() throws Exception {
		User user = signedIn("alice");
		String rows = "[{\"userid\":\"bob\",\"type\":\"NATIVE\",\"permission\":\"EDIT\",\"usageLimit\":{\"rules\":5}}]";
		try (Statics statics = new Statics()) {
			// The real reader runs, so the row's limit is read and refused
			statics.limits.when(() -> SecurityModelUsageLimitUtils.readJson(anyString())).thenCallRealMethod();

			Response response = resource.propagateCatalogDependencyPermissions(requestFor(user),
					form("catalogId", "p1", "userpermissions", rows));

			assertEquals(400, response.getStatus());
			statics.catalog.verify(() -> SecurityCatalogDependencyUtils.giveAccessToDependencies(any(), any(), any(),
					any(), any(), any(), any()), never());
		}
	}

	private static MultivaluedMap<String, String> form(String... pairs) {
		MultivaluedMap<String, String> form = new MultivaluedHashMap<>();
		for (int i = 0; i < pairs.length; i += 2) {
			form.add(pairs[i], pairs[i + 1]);
		}
		return form;
	}

	private static User signedIn(String id) {
		AccessToken token = new AccessToken();
		token.setProvider(AuthProvider.NATIVE);
		token.setId(id);
		User user = new User();
		user.setAccessToken(token);
		return user;
	}

	private static HttpServletRequest requestFor(User user) {
		HttpServletRequest request = mock(HttpServletRequest.class);
		HttpSession session = mock(HttpSession.class);
		// ResourceUtility.respond logs the endpoint as the method and the path
		when(request.getMethod()).thenReturn("POST");
		when(request.getRequestURI()).thenReturn("/Monolith/api/auth/catalogDependency");
		when(request.getSession(false)).thenReturn(session);
		when(session.getAttribute(Constants.SESSION_USER)).thenReturn(user);
		return request;
	}

	private static HttpServletRequest signedOut() {
		HttpServletRequest request = mock(HttpServletRequest.class);
		when(request.getMethod()).thenReturn("GET");
		when(request.getRequestURI()).thenReturn("/Monolith/api/auth/catalogDependency");
		return request;
	}

	private static Object body(Response response) throws Exception {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		((StreamingOutput) response.getEntity()).write(out);
		return new Gson().fromJson(out.toString(StandardCharsets.UTF_8), Object.class);
	}

	private static String errorOf(Response response) throws Exception {
		return (String) ((Map<?, ?>) body(response)).get(Constants.ERROR_MESSAGE);
	}

	/**
	 * The Semoss statics these endpoints call, mocked for one test. The item whose
	 * dependencies are propagated is a CODE app the user can edit, unless a test
	 * says otherwise.
	 */
	private static final class Statics implements AutoCloseable {

		// WebUtility.getResponse records every error response through
		// UserAuditTrailUtils, which is mocked so the refusals here record nothing
		private final MockedStatic<UserAuditTrailUtils> audit = Mockito.mockStatic(UserAuditTrailUtils.class);
		private final MockedStatic<CatalogAdminSettings> settings = Mockito.mockStatic(CatalogAdminSettings.class);
		private final MockedStatic<SecurityAdminUtils> admin = Mockito.mockStatic(SecurityAdminUtils.class);
		private final MockedStatic<SecurityCatalogDependencyUtils> catalog = Mockito
				.mockStatic(SecurityCatalogDependencyUtils.class);
		private final MockedStatic<UserCatalogDependencyAccess> access = Mockito
				.mockStatic(UserCatalogDependencyAccess.class);
		private final MockedStatic<SecurityModelUsageLimitUtils> limits = Mockito
				.mockStatic(SecurityModelUsageLimitUtils.class);

		private Statics() {
			catalog.when(() -> SecurityCatalogDependencyUtils.resolveCatalogTypeForEditor(any(), anyString()))
					.thenReturn("CODE");
		}

		@Override
		public void close() {
			limits.close();
			access.close();
			catalog.close();
			admin.close();
			settings.close();
			audit.close();
		}
	}
}
