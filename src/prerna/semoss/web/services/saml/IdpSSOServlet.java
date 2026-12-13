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

import java.io.IOException;
import java.util.Map;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import jakarta.servlet.ServletException;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import prerna.auth.AuthProvider;
import prerna.auth.User;
import prerna.util.Constants;
import prerna.util.Utility;
import prerna.web.conf.NoUserExistsFilter;
import prerna.web.conf.util.SSOUtil;
import prerna.web.services.util.RedirectUtility;

/**
 * Handles the IdP-initiated login entry point.
 *
 * <p>
 * It answers at {@link #PATH}, where {@code IdpSamlFilter} sends everyone who
 * is not signed in. {@code /samlLogin/} is a deprecated address for it, which
 * still answers and logs a warning that names {@link #PATH}. It is used when
 * the Identity Provider (IdP) should start authentication immediately. Its
 * responsibility is to:
 *
 * <ol>
 * <li>Validate and preserve any post-login redirect target in the HTTP
 * session.</li>
 * <li>Ask {@link SSOUtil} to load SP/IdP metadata and runtime SSO
 * parameters.</li>
 * <li>Build the IdP initiation URL and redirect the browser to the IdP.</li>
 * </ol>
 *
 * <p>
 * After the user authenticates at the IdP, the IdP posts the SAML response back
 * to {@code SamlVerifierServlet}, which completes local login/session creation.
 */
@WebServlet({ IdpSSOServlet.PATH, "/samlLogin/*" })
public class IdpSSOServlet extends HttpServlet {

	private static final long serialVersionUID = 1L;
	private static final Logger classLogger = LogManager.getLogger(IdpSSOServlet.class);

	/**
	 * Where the servlet answers, within the application.
	 */
	public static final String PATH = "/IdpSSOServlet";

	public IdpSSOServlet() {
		super();
	}

	/**
	 * Entry point for IdP-initiated SSO.
	 *
	 * <p>
	 * Connection to the other SAML classes:
	 *
	 * <ol>
	 * <li>{@code IdpSamlFilter} sends unauthenticated users here.</li>
	 * <li>This servlet reads SSO metadata through {@link SSOUtil} and redirects to
	 * the IdP.</li>
	 * <li>{@code SamlVerifierServlet} receives and verifies the IdP callback
	 * assertion.</li>
	 * </ol>
	 */
	@Override
	protected void doGet(HttpServletRequest request, HttpServletResponse response)
			throws ServletException, IOException {
		// /samlLogin/ is a deprecated address for this servlet that still answers
		if (!PATH.equals(request.getServletPath())) {
			classLogger.warn("Requests to {} are deprecated: use {} in links and loginPath settings",
					request.getServletPath(), PATH);
		}

		// NoUserExistsFilter covers /api/* only, so a SAML login checks for
		// the first admin itself before it signs anyone in
		if (NoUserExistsFilter.needsInitialAdmin()) {
			response.sendRedirect(NoUserExistsFilter.getAdminSetupUrl());
			return;
		}

		// if a redirect is given, validate it
		String redirect = request.getParameter("redirect");
		boolean hasRedirect = (redirect != null && !(redirect = redirect.trim()).isEmpty());
		if (hasRedirect) {
			// one policy: relative, this origin, the configured
			// UI, redirect_allowed_origins or WHITE_LIST_DOMAINS
			// only the checked value is used from here on
			redirect = RedirectUtility.allowedReturnUrl(request, redirect);
			if (redirect == null) {
				response.sendError(HttpServletResponse.SC_FORBIDDEN, " Provided redirect is unauthorized");
				return;
			}
		}

		// if already logged in
		// then nothing to do, redirect
		if (request.getSession(false) != null) {
			HttpSession session = request.getSession();
			User user = ((User) session.getAttribute(Constants.SESSION_USER));
			if (user != null && user.getAccessToken(AuthProvider.SAML) != null && hasRedirect) {
				response.setStatus(302);
				response.sendRedirect(redirect);
				return;
			}
		}

		// not already logged in
		// if we are specifying the redirect
		// set it here so after the login we redirect to the correct page
		if (hasRedirect) {
			HttpSession session = request.getSession();
			classLogger.info("Setting new redirect value to {}", Utility.cleanLogString(redirect));
			session.setAttribute(SSOUtil.SAML_REDIRECT_KEY, redirect);
		}

		classLogger.info("Starting IDP initiated SSO.");
		SSOUtil util = SSOUtil.getInstance();
		// Configure OpenAM/Fedlet metadata and endpoint values used to build the IdP
		// URL.
		util.configureSSO(request, response);
		Map<String, String> map = util.getSSOMap();
		String idpBaseUrl = map.get("idpBaseUrl");
		String idpMetaAlias = map.get("idpMetaAlias");
		String spEntityID = map.get("spEntityID");
		String idpRequest = new StringBuilder(idpBaseUrl)
				.append("/idpssoinit?NameIDFormat=urn:oasis:names:tc:SAML:2.0:nameid-format:transient&metaAlias=")
				.append(idpMetaAlias).append("&spEntityID=").append(spEntityID)
				.append("&binding=urn:oasis:names:tc:SAML:2.0:bindings:HTTP-POST").toString();
		// Browser leaves this app here and authenticates at the IdP.
		// The successful callback returns to SamlVerifierServlet.
		classLogger.info("Redirect request created and redirecting to IDP now. IDPRequest - {}", idpRequest);
		response.sendRedirect(idpRequest);
	}

}
