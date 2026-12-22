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

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.PrintWriter;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import com.sun.identity.plugin.session.SessionException;
import com.sun.identity.saml2.common.SAML2Exception;
import com.sun.identity.saml2.profile.SPSingleLogout;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import prerna.util.SocialPropertiesUtil;
import prerna.web.conf.util.SSOUtil;
import prerna.web.services.util.LogoutUtility;

class SamlLogoutServletTest {

	private static final String LOGIN_PAGE = "https://semoss.example.com/SemossWeb/";
	private static final String LOGOUT_PAGE = "https://semoss.example.com/Monolith/logout/";

	@Test
	void needsALogoutMessage() throws Exception {
		try (Statics statics = new Statics()) {
			HttpServletResponse resp = mock(HttpServletResponse.class);

			new SamlLogoutServlet().doGet(request(Map.of("RelayState", LOGIN_PAGE)), resp);

			verify(resp).sendError(eq(HttpServletResponse.SC_BAD_REQUEST), anyString());
			statics.logout.verifyNoInteractions();
		}
	}

	@Test
	void answersTheIdentityProvidersLogoutRequest() throws Exception {
		try (Statics statics = new Statics()) {
			HttpServletRequest req = request(Map.of("SAMLRequest", "request", "RelayState", "state"));
			HttpServletResponse resp = mock(HttpServletResponse.class);
			PrintWriter out = mock(PrintWriter.class);
			when(resp.getWriter()).thenReturn(out);

			new SamlLogoutServlet().doGet(req, resp);

			verify(statics.util).configureSSO(req, resp);
			statics.logout.verify(() -> SPSingleLogout.processLogoutRequest(req, resp, out, "request", "state"));
			verify(resp, never()).sendRedirect(anyString());
		}
	}

	@Test
	void refusesALogoutRequestTheLibraryCannotUse() throws Exception {
		for (Exception failure : List.of(new SAML2Exception("bad signature"), new SessionException("no session"),
				new NullPointerException())) {
			try (Statics statics = new Statics()) {
				statics.logout.when(() -> SPSingleLogout.processLogoutRequest(any(), any(), any(), anyString(), any()))
						.thenThrow(failure);
				HttpServletResponse resp = mock(HttpServletResponse.class);

				new SamlLogoutServlet().doGet(request(Map.of("SAMLRequest", "request")), resp);

				verify(resp).sendError(eq(HttpServletResponse.SC_BAD_REQUEST), anyString());
				verify(resp, never()).sendRedirect(anyString());
			}
		}
	}

	@Test
	void takesTheUserOnToTheLoginPageAfterALogoutThatStartedHere() throws Exception {
		try (Statics statics = new Statics()) {
			// the relay state is not signed, so it is not followed
			HttpServletRequest req = request(
					Map.of("SAMLResponse", "response", "RelayState", "https://elsewhere.example.org/"));
			HttpServletResponse resp = mock(HttpServletResponse.class);

			new SamlLogoutServlet().doGet(req, resp);

			statics.logout
					.verify(() -> SPSingleLogout.processLogoutResponse(eq(req), eq(resp), eq("response"), isNull()));
			verify(resp).sendRedirect(LOGIN_PAGE);
		}
	}

	@Test
	void takesTheUserOnToTheLogoutPageWhenThereIsOne() throws Exception {
		try (Statics statics = new Statics()) {
			HttpServletRequest req = request(Map.of("SAMLResponse", "response"));
			statics.pages.when(() -> LogoutUtility.getLogoutPageUrl(req)).thenReturn(LOGOUT_PAGE);
			HttpServletResponse resp = mock(HttpServletResponse.class);

			new SamlLogoutServlet().doGet(req, resp);

			verify(resp).sendRedirect(LOGOUT_PAGE);
		}
	}

	@Test
	void takesTheUserOnWhenTheIdentityProviderCouldNotSignThemOut() throws Exception {
		for (Exception failure : List.of(new SAML2Exception("bad signature"), new SessionException("no session"),
				new NullPointerException())) {
			try (Statics statics = new Statics()) {
				statics.logout.when(() -> SPSingleLogout.processLogoutResponse(any(), any(), anyString(), any()))
						.thenThrow(failure);
				HttpServletResponse resp = mock(HttpServletResponse.class);

				new SamlLogoutServlet().doGet(request(Map.of("SAMLResponse", "response")), resp);

				verify(resp).sendRedirect(LOGIN_PAGE);
			}
		}
	}

	@Test
	void stopsWhenSamlIsNotSetUp() throws Exception {
		try (Statics statics = new Statics()) {
			HttpServletResponse resp = mock(HttpServletResponse.class);
			when(resp.isCommitted()).thenReturn(true);

			new SamlLogoutServlet().doGet(request(Map.of("SAMLRequest", "request")), resp);

			statics.logout.verifyNoInteractions();
		}
	}

	private static HttpServletRequest request(Map<String, String> params) {
		HttpServletRequest req = mock(HttpServletRequest.class);
		when(req.getParameter(anyString())).thenAnswer(inv -> params.get(inv.getArgument(0)));
		return req;
	}

	/**
	 * The federation library, and the settings that say where a logout ends.
	 */
	private static final class Statics implements AutoCloseable {

		private final SSOUtil util = mock(SSOUtil.class);
		private final MockedStatic<SSOUtil> sso = mockStatic(SSOUtil.class);
		private final MockedStatic<SPSingleLogout> logout = mockStatic(SPSingleLogout.class);
		private final MockedStatic<LogoutUtility> pages = mockStatic(LogoutUtility.class);
		private final MockedStatic<SocialPropertiesUtil> social = mockStatic(SocialPropertiesUtil.class);

		private Statics() {
			sso.when(SSOUtil::getInstance).thenReturn(util);
			SocialPropertiesUtil properties = mock(SocialPropertiesUtil.class);
			when(properties.getLoginRedirect()).thenReturn(LOGIN_PAGE);
			social.when(SocialPropertiesUtil::getInstance).thenReturn(properties);
		}

		@Override
		public void close() {
			social.close();
			pages.close();
			logout.close();
			sso.close();
		}
	}

}
