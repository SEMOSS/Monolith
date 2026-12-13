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

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.sun.identity.plugin.session.SessionException;
import com.sun.identity.saml2.common.SAML2Constants;
import com.sun.identity.saml2.common.SAML2Exception;
import com.sun.identity.saml2.profile.SPSingleLogout;

import jakarta.servlet.ServletException;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import prerna.util.SocialPropertiesUtil;
import prerna.web.conf.util.SSOUtil;
import prerna.web.services.util.LogoutUtility;

/**
 * Where the identity provider sends the browser to sign a user out.
 *
 * <p>
 * It does so in two cases:
 *
 * <ol>
 * <li>The user signed out here first. {@link SamlSingleLogout} sent them to the
 * identity provider with a logout request, and they come back with its
 * answer.</li>
 * <li>The user signed out at the identity provider, or at another application
 * it signed them in to. The browser brings a logout request, which
 * {@link SamlLogoutAdapter} carries out, and goes back with the answer.</li>
 * </ol>
 */
@WebServlet(SamlSingleLogout.PATH)
public class SamlLogoutServlet extends HttpServlet {

	private static final long serialVersionUID = 1L;
	private static final Logger classLogger = LogManager.getLogger(SamlLogoutServlet.class);

	@Override
	protected void doGet(HttpServletRequest request, HttpServletResponse response)
			throws ServletException, IOException {
		// a logout request comes when the user signed out at the identity
		// provider or at another application it signed them in to. A logout
		// response comes back from a sign out that started here
		// (UserResource.logout)
		String logoutRequest = request.getParameter(SAML2Constants.SAML_REQUEST);
		String logoutResponse = request.getParameter(SAML2Constants.SAML_RESPONSE);
		if (logoutRequest == null && logoutResponse == null) {
			response.sendError(HttpServletResponse.SC_BAD_REQUEST, "A SAML logout message is required");
			return;
		}

		// loads the federation settings the library reads, and answers with an
		// error itself when they cannot be read
		SSOUtil.getInstance().configureSSO(request, response);
		if (response.isCommitted()) {
			return;
		}

		if (logoutRequest != null) {
			answerLogoutRequest(logoutRequest, request, response);
		} else {
			finishLogout(logoutResponse, request, response);
		}
	}

	/**
	 * Signs the user out because the identity provider asked to, and sends the
	 * browser back to it with the result.
	 *
	 * @param logoutRequest the identity provider's message
	 * @param request       the request that carries it
	 * @param response      the response the browser goes back with
	 * @throws IOException if the response cannot be written
	 */
	private static void answerLogoutRequest(String logoutRequest, HttpServletRequest request,
			HttpServletResponse response) throws IOException {
		try {
			// the library reads and checks the request, has SamlLogoutAdapter end
			// the session it names (the fedletAdapter of sp-extended.xml), and
			// sends the browser back to the identity provider with its answer
			SPSingleLogout.processLogoutRequest(request, response, response.getWriter(), logoutRequest,
					request.getParameter(SAML2Constants.RELAY_STATE));
		} catch (SAML2Exception | SessionException | RuntimeException e) {
			// the library throws either kind for a message it cannot read
			classLogger.error("Unable to process the identity provider's logout request", e);
			response.sendError(HttpServletResponse.SC_BAD_REQUEST, "The logout request is not valid");
		}
	}

	/**
	 * Takes the browser on from the identity provider after a logout that started
	 * here. The session ended before the browser left, so the identity provider's
	 * answer only matters to the log.
	 *
	 * @param logoutResponse the identity provider's message
	 * @param request        the request that carries it
	 * @param response       the response the browser goes on with
	 * @throws IOException if the redirect cannot be sent
	 */
	private static void finishLogout(String logoutResponse, HttpServletRequest request, HttpServletResponse response)
			throws IOException {
		try {
			SPSingleLogout.processLogoutResponse(request, response, logoutResponse, null);
		} catch (SAML2Exception | SessionException | RuntimeException e) {
			// the library throws either kind for a message it cannot read
			classLogger.error("The identity provider did not confirm that the user is signed out there", e);
		}

		// the page any other sign out ends on, else the login page
		String logoutPage = LogoutUtility.getLogoutPageUrl(request);
		response.sendRedirect(logoutPage != null ? logoutPage : SocialPropertiesUtil.getInstance().getLoginRedirect());
	}

}
