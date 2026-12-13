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
package prerna.web.services.util;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import prerna.web.conf.AbstractSamlFilter;
import prerna.web.conf.DBLoader;
import prerna.web.conf.UserSessionLoader;

/**
 * Ends a user's session and knows which page comes after it.
 */
public final class LogoutUtility {

	private static final String LOGOUT_PAGE = "/logout/";

	private LogoutUtility() {

	}

	/**
	 * Gets the page a user ends on once they are signed out, where that is not the
	 * login page. It is the {@code custom-logout-url} of web.xml, else the logout
	 * page when {@code use-logout-page} is on. When everyone is sent to SAML it is
	 * the logout page too, since the login page signs the user in again.
	 *
	 * @param request the request that signs the user out
	 * @return the page's full URL, null when the user ends on the login page
	 */
	public static String getLogoutPageUrl(HttpServletRequest request) {
		// an address the deployment set in web.xml comes first
		String customUrl = DBLoader.getCustomLogoutUrl();
		if (customUrl != null && !customUrl.isEmpty()) {
			return customUrl;
		}
		// the SAML filters cover /api/*, which the login page calls as it opens,
		// so with one of them on the login page sends the user straight back
		// to SAML. The logout page is outside them
		if (!DBLoader.useLogoutPage() && !AbstractSamlFilter.isActive()) {
			return null;
		}

		// the /logout/ page of this application, on the address the request
		// came to
		String scheme = WebUtility.inputSanitizer(request.getScheme());
		if (!scheme.trim().equalsIgnoreCase("https") && !scheme.trim().equalsIgnoreCase("http")) {
			throw new IllegalArgumentException("scheme is invalid, please input proper scheme");
		}
		String serverName = WebUtility.inputSanitizer(request.getServerName()); // hostname.com
		int serverPort = request.getServerPort(); // 8080
		String contextPath = WebUtility.inputSanitizer(request.getContextPath()); // /Monolith

		String url = scheme + "://" + serverName;
		if (serverPort != 80 && serverPort != 443) {
			url += ":" + serverPort;
		}
		return url + contextPath + LOGOUT_PAGE;
	}

	/**
	 * Ends a session because its user signed out, which is how the user tracking
	 * records it.
	 *
	 * @param session the session to end
	 * @param request the request that signs the user out
	 */
	public static void endSession(HttpSession session, HttpServletRequest request) {
		// UserSessionLoader.sessionDestroyed reads these to record a sign out by
		// the user, from this address, rather than a session that timed out
		session.setAttribute(UserSessionLoader.IS_USER_LOGOUT, true);
		session.setAttribute(UserSessionLoader.USER_LOGOUT_IP_ADDR, WebUtility.getClientIp(request));
		// ending the session also backs up the user's asset projects
		session.invalidate();
	}

}
