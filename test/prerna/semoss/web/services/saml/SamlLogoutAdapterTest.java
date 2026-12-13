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
package prerna.semoss.web.services.saml;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.MockedStatic;

import com.sun.identity.saml2.common.SAML2Constants;
import com.sun.identity.saml2.protocol.LogoutRequest;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import prerna.web.services.util.LogoutUtility;

class SamlLogoutAdapterTest {

	private static final String IDP = "https://idp.example.com/openam";
	private static final String NAME_ID_XML = "<saml:NameID xmlns:saml=\"urn:oasis:names:tc:SAML:2.0:assertion\">ada</saml:NameID>";

	@ParameterizedTest
	@MethodSource("ownLogouts")
	void endsTheSessionOfTheLoginTheIdentityProviderNames(String sessionIndex, List<String> requested)
			throws Exception {
		HttpSession session = session(new SamlLogin(IDP, NAME_ID_XML, sessionIndex));

		assertLogout(session, IDP, "ada", requested, true, true);
	}

	private static Stream<Arguments> ownLogouts() {
		return Stream.of(Arguments.of("s-1", List.of("s-1")), Arguments.of("s-1", List.of("s-0", "s-1")),
				// a request that names no session is for all of the user's
				Arguments.of("s-1", List.of()), Arguments.of("s-1", null),
				// a login the identity provider gave no session
				Arguments.of(null, List.of("s-1")));
	}

	@ParameterizedTest
	@MethodSource("otherLogouts")
	void keepsTheSessionOfAnotherLogin(String idp, String nameId, List<String> requested) throws Exception {
		HttpSession session = session(new SamlLogin(IDP, NAME_ID_XML, "s-1"));

		assertLogout(session, idp, nameId, requested, false, false);
	}

	private static Stream<Arguments> otherLogouts() {
		return Stream.of(Arguments.of("https://other.example.com", "ada", List.of("s-1")),
				Arguments.of(IDP, "bob", List.of("s-1")), Arguments.of(IDP, "ada", List.of("s-2")));
	}

	@Test
	void hasNothingToEndWithoutASamlLogin() throws Exception {
		assertLogout(null, IDP, "ada", List.of("s-1"), true, false);
		// a session that did not come from SAML
		assertLogout(mock(HttpSession.class), IDP, "ada", List.of("s-1"), true, false);
	}

	private static void assertLogout(HttpSession session, String idp, String nameId, List<String> sessionIndexes,
			boolean signedOut, boolean ended) throws Exception {
		HttpServletRequest request = mock(HttpServletRequest.class);
		when(request.getSession(false)).thenReturn(session);
		try (MockedStatic<LogoutUtility> logout = mockStatic(LogoutUtility.class)) {
			assertEquals(signedOut,
					new SamlLogoutAdapter().doFedletSLO(request, mock(HttpServletResponse.class),
							mock(LogoutRequest.class), "https://semoss.example.com/sp", idp, sessionIndexes, nameId,
							SAML2Constants.HTTP_REDIRECT));

			if (ended) {
				logout.verify(() -> LogoutUtility.endSession(session, request));
			} else {
				logout.verify(() -> LogoutUtility.endSession(any(), any()), never());
			}
		}
	}

	private static HttpSession session(SamlLogin login) {
		HttpSession session = mock(HttpSession.class);
		when(session.getAttribute("SAML_LOGIN")).thenReturn(login);
		return session;
	}

}
