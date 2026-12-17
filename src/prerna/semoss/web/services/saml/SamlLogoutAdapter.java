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

import java.util.List;
import java.util.Map;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.sun.identity.saml2.assertion.AssertionFactory;
import com.sun.identity.saml2.common.SAML2Exception;
import com.sun.identity.saml2.plugins.FedletAdapter;
import com.sun.identity.saml2.protocol.LogoutRequest;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import prerna.util.Utility;
import prerna.web.services.util.LogoutUtility;

/**
 * Ends the browser's session when the identity provider asks for its user to be
 * signed out. The federation library checks the request first, and calls the
 * adapter that the {@code fedletAdapter} attribute of sp-extended.xml names.
 */
public class SamlLogoutAdapter extends FedletAdapter {

	private static final Logger classLogger = LogManager.getLogger(SamlLogoutAdapter.class);

	@Override
	public void initialize(Map initParams) {
		// it has no settings
	}

	/**
	 * Ends the session, unless it belongs to another login than the one the
	 * identity provider names.
	 *
	 * @return true when the user has no session left, which is also the case when
	 *         there was none to end
	 */
	@Override
	public boolean doFedletSLO(HttpServletRequest request, HttpServletResponse response, LogoutRequest logoutReq,
			String hostedEntityID, String idpEntityID, List siList, String nameIDValue, String binding)
			throws SAML2Exception {
		// the browser brings the logout request, so its own session is the one
		// to end. Without a SAML login there is nothing to end, which counts as
		// signed out
		HttpSession session = request.getSession(false);
		SamlLogin login = SamlLogin.get(session);
		if (login == null) {
			return true;
		}
		// the request names the user and their identity provider session. A
		// session of another user, or of a later login, stays
		if (!isLoginOf(login, idpEntityID, nameIDValue, siList)) {
			classLogger.warn("The identity provider {} asked to sign out a login that is not this session's",
					Utility.cleanLogString(idpEntityID));
			return false;
		}

		// ends it the way UserResource.logout does, so the audit trail records
		// the user's sign out
		LogoutUtility.endSession(session, request);
		return true;
	}

	/**
	 * Whether a login is the one an identity provider names.
	 *
	 * @param login          the session's login
	 * @param idpEntityId    the identity provider
	 * @param nameId         the user's NameID
	 * @param sessionIndexes the identity provider's sessions, null or empty for all
	 *                       of the user's
	 * @return true when it is
	 * @throws SAML2Exception if the login's NameID cannot be read
	 */
	private static boolean isLoginOf(SamlLogin login, String idpEntityId, String nameId, List<?> sessionIndexes)
			throws SAML2Exception {
		// a request that names no session index, or a login saved without one,
		// matches on the identity provider and the user alone
		return login.idpEntityId().equals(idpEntityId)
				&& AssertionFactory.getInstance().createNameID(login.nameId()).getValue().equals(nameId)
				&& (sessionIndexes == null || sessionIndexes.isEmpty() || login.sessionIndex() == null
						|| sessionIndexes.contains(login.sessionIndex()));
	}

}
