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
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.sun.identity.plugin.session.SessionException;
import com.sun.identity.saml2.assertion.AssertionFactory;
import com.sun.identity.saml2.common.SAML2Constants;
import com.sun.identity.saml2.common.SAML2Exception;
import com.sun.identity.saml2.jaxb.metadata.EndpointType;
import com.sun.identity.saml2.jaxb.metadata.IDPSSODescriptorElement;
import com.sun.identity.saml2.jaxb.metadata.SPSSODescriptorElement;
import com.sun.identity.saml2.meta.SAML2MetaException;
import com.sun.identity.saml2.meta.SAML2MetaManager;
import com.sun.identity.saml2.profile.LogoutUtil;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;
import jakarta.servlet.http.HttpSession;
import prerna.web.conf.util.SSOUtil;

/**
 * Signs a user out at the identity provider that signed them in.
 *
 * <p>
 * Both sides have to take part, over the HTTP-Redirect binding: idp.xml names a
 * SingleLogoutService to send the user to, and sp.xml names one that ends in
 * {@link #PATH}, where {@link SamlLogoutServlet} receives them back.
 */
public final class SamlSingleLogout {

	private static final Logger classLogger = LogManager.getLogger(SamlSingleLogout.class);

	/**
	 * Where the identity provider sends the browser, within the application.
	 */
	public static final String PATH = "/saml/logout";

	private static final String REALM = "/";

	private SamlSingleLogout() {

	}

	/**
	 * Gets the address that signs the session's user out at the identity provider.
	 * The address carries the logout request, so it is only good for this session
	 * and has to be read before the session ends.
	 *
	 * @param session  the session that is about to end
	 * @param request  the request that ends it
	 * @param response the response to that request, which is left as it is
	 * @return the address, null when the user did not sign in with SAML or one of
	 *         the two sides takes no part in single logout
	 */
	public static String getIdentityProviderLogoutUrl(HttpSession session, HttpServletRequest request,
			HttpServletResponse response) {
		// only a session that began with a SAML login has a user to sign out at
		// the identity provider (SamlVerifierServlet saved the login)
		SamlLogin login = SamlLogin.get(session);
		if (login == null || !SSOUtil.getInstance().isConfigured()) {
			return null;
		}

		try {
			SAML2MetaManager manager = new SAML2MetaManager();
			// this application's own entry in the federation settings (sp.xml)
			String metaAlias = SSOUtil.getInstance().getSSOMap().get("metaAlias");
			List<EndpointType> idpServices = getIdentityProviderServices(manager, login.idpEntityId());
			// both sides have to take part: idp.xml takes logout requests by
			// redirect, and sp.xml has the identity provider send the browser
			// back to PATH. Otherwise the user signs out of this application only
			if (!hasRedirectService(idpServices)
					|| !receivesTheUserBack(manager, manager.getEntityByMetaAlias(metaAlias))) {
				return null;
			}

			// the library builds the logout request for this login and answers
			// with a redirect to the identity provider that carries it.
			// RedirectReader keeps that address instead of sending it, so the
			// caller ends the session before the browser leaves
			Map<String, String> params = new HashMap<>();
			params.put(SAML2Constants.ROLE, SAML2Constants.SP_ROLE);
			RedirectReader redirect = new RedirectReader(response);
			LogoutUtil.doLogout(metaAlias, login.idpEntityId(), idpServices, null, SAML2Constants.HTTP_REDIRECT, null,
					login.sessionIndex(), AssertionFactory.getInstance().createNameID(login.nameId()), request,
					redirect, params, null);
			return redirect.location;
		} catch (SAML2Exception | SessionException e) {
			// the user still signs out of this application
			classLogger.error("Unable to build the request that signs the user out at the identity provider", e);
			return null;
		}
	}

	/**
	 * Gets where an identity provider receives logout requests.
	 *
	 * @param manager     reads the metadata files
	 * @param idpEntityId the identity provider
	 * @return its SingleLogoutService entries, empty when it has none
	 * @throws SAML2MetaException if the metadata cannot be read
	 */
	private static List<EndpointType> getIdentityProviderServices(SAML2MetaManager manager, String idpEntityId)
			throws SAML2MetaException {
		IDPSSODescriptorElement idp = manager.getIDPSSODescriptor(REALM, idpEntityId);
		return idp == null ? List.of() : toEndpoints(idp.getSingleLogoutService());
	}

	/**
	 * Whether sp.xml names this application's own page as the place the identity
	 * provider sends the user back to.
	 *
	 * @param manager    reads the metadata files
	 * @param spEntityId the name this application goes by at the identity provider
	 * @return true when {@link SamlLogoutServlet} receives the user back
	 * @throws SAML2MetaException if the metadata cannot be read
	 */
	private static boolean receivesTheUserBack(SAML2MetaManager manager, String spEntityId) throws SAML2MetaException {
		SPSSODescriptorElement sp = manager.getSPSSODescriptor(REALM, spEntityId);
		if (sp == null) {
			return false;
		}
		for (EndpointType service : toEndpoints(sp.getSingleLogoutService())) {
			if (SAML2Constants.HTTP_REDIRECT.equals(service.getBinding()) && service.getLocation() != null
					&& service.getLocation().endsWith(PATH)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Whether one of the services is reached by redirecting the browser.
	 *
	 * @param services the services
	 * @return true when one is
	 */
	private static boolean hasRedirectService(List<EndpointType> services) {
		for (EndpointType service : services) {
			if (SAML2Constants.HTTP_REDIRECT.equals(service.getBinding())) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Reads the endpoints out of the untyped list the metadata classes hold.
	 *
	 * @param services the list, or null
	 * @return the endpoints, empty when there are none
	 */
	private static List<EndpointType> toEndpoints(List<?> services) {
		List<EndpointType> endpoints = new ArrayList<>();
		if (services != null) {
			for (Object service : services) {
				if (service instanceof EndpointType endpoint) {
					endpoints.add(endpoint);
				}
			}
		}
		return endpoints;
	}

	/**
	 * A response that keeps the address it is told to redirect to instead of
	 * redirecting. The federation library answers with the redirect itself, while
	 * the browser leaves the page only once the session has ended.
	 */
	private static final class RedirectReader extends HttpServletResponseWrapper {

		private String location;

		private RedirectReader(HttpServletResponse response) {
			super(response);
		}

		@Override
		public void sendRedirect(String location) throws IOException {
			this.location = location;
		}

	}

}
