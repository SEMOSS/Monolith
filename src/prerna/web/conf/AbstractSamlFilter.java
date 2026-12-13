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
package prerna.web.conf;

import java.io.IOException;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.FilterConfig;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import prerna.auth.User;
import prerna.util.Constants;
import prerna.util.Utility;
import prerna.util.ValueUtils;
import prerna.web.conf.util.SSOUtil;
import prerna.web.services.util.RedirectUtility;
import prerna.web.services.util.WebUtility;

/**
 * Sends everyone who is not signed in to SAML.
 *
 * <p>
 * How it connects to the SAML flow:
 *
 * <ol>
 * <li>A request without a signed in user reaches the filter, which keeps the
 * page to return to under {@link SSOUtil#SAML_REDIRECT_KEY}.</li>
 * <li>The browser is redirected to the subclass's login path, where
 * {@code IdpSSOServlet} or {@code SpSSOServlet} starts the login.</li>
 * <li>{@code SamlVerifierServlet} signs the user in, and from then on their
 * requests pass through the filter.</li>
 * </ol>
 *
 * <p>
 * Its {@code customDomain} init param is a parent domain whose subdomains share
 * the session cookie the filter issues. A subclass can also name an address
 * outside the application to send the browser to (see {@link #getLoginUrl()}).
 */
public abstract class AbstractSamlFilter implements Filter {

	private static final Logger classLogger = LogManager.getLogger(AbstractSamlFilter.class);

	private static final String CUSTOM_DOMAIN = "customDomain";

	private static volatile boolean active = false;

	private String customDomainForCookie;

	/**
	 * Whether everyone without a session is sent to SAML, which is the case once
	 * web.xml declares one of the SAML filters. Signing out is then only complete
	 * when the user leaves for a page outside the filter.
	 *
	 * @return true when a SAML filter is in use
	 */
	public static boolean isActive() {
		return active;
	}

	/**
	 * Gets the path, within the application, where a SAML login starts.
	 *
	 * @return the path, such as {@code /SpSSOServlet}
	 */
	protected abstract String getLoginPath();

	/**
	 * Gets an address outside the application to send the browser to in place of
	 * the login path.
	 *
	 * @return the address, or null to use {@link #getLoginPath()}
	 */
	protected String getLoginUrl() {
		return null;
	}

	@Override
	public void init(FilterConfig filterConfig) throws ServletException {
		customDomainForCookie = ValueUtils.trimToNull(filterConfig.getInitParameter(CUSTOM_DOMAIN));
		active = true;
	}

	@Override
	public void destroy() {
		active = false;
	}

	/**
	 * Lets a request with a signed in user through, and answers any other with a
	 * redirect to SAML.
	 */
	@Override
	public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
			throws IOException, ServletException {
		HttpServletRequest httpRequest = (HttpServletRequest) request;
		HttpServletResponse httpResponse = (HttpServletResponse) response;

		// a user in the session is signed in already
		HttpSession session = httpRequest.getSession(false);
		User user = null;
		if (session != null) {
			user = (User) session.getAttribute(Constants.SESSION_USER);
		}
		if (user != null) {
			chain.doFilter(request, response);
			return;
		}

		classLogger.info("Starting saml transaction.");
		if (session == null) {
			session = httpRequest.getSession(true);
		}

		// the full address of the request, such as
		// http://localhost:8080/Monolith/api/engine/runPixel
		String fullUrl = WebUtility.cleanHttpResponse(httpRequest.getRequestURL().toString());
		boolean isPortalUrl = fullUrl.contains("/public_home/");

		// the page to return to once the user is signed in, which
		// SamlVerifierServlet reads from the session. The referer is checked
		// raw, since html-encoding it first would corrupt valid addresses
		String referer = httpRequest.getHeader("referer");
		String redirectAfterLogin;
		if (isPortalUrl) {
			// a portal visit returns to the portal itself, whatever the referer
			classLogger.info("Setting session redirect value to the request URL = {}",
					Utility.cleanLogString(fullUrl));
			redirectAfterLogin = fullUrl;
		} else if (referer != null) {
			// the referer is attacker controllable, so only an allowed
			// destination is kept
			redirectAfterLogin = RedirectUtility.allowedReturnUrl(httpRequest, referer);
			classLogger.info("Setting session redirect value to referer = {}",
					Utility.cleanLogString(String.valueOf(redirectAfterLogin)));
		} else {
			classLogger.info("No session redirect value found...");
			redirectAfterLogin = null;
		}
		session.setAttribute(SSOUtil.SAML_REDIRECT_KEY, redirectAfterLogin);

		// a location header makes the browser move by itself, which a document
		// or frame navigation needs, such as a portal, where no UI reads the
		// redirect header. A call from the UI's scripts gets no location, since
		// the browser would follow it and hand the UI a login page as the
		// response. Sec-Fetch-Dest says which kind of request this is; without
		// it (some scripts or older browsers) a portal address counts as a
		// navigation
		String fetchDest = httpRequest.getHeader("Sec-Fetch-Dest");
		boolean addLocation = (fetchDest == null && isPortalUrl) || "document".equalsIgnoreCase(fetchDest)
				|| "iframe".equalsIgnoreCase(fetchDest);

		// the deployment name of the application, such as /Monolith
		String contextPath = request.getServletContext().getContextPath();

		// a session cookie on the parent domain, so that the applications under
		// it share one session
		if (customDomainForCookie != null) {
			Cookie k = new Cookie(DBLoader.getSessionIdKey(), session.getId());
			k.setHttpOnly(true);
			k.setSecure(request.isSecure());
			k.setPath(contextPath);
			k.setDomain(customDomainForCookie);
			httpResponse.addCookie(k);
			// any other session cookie the browser sent carries this session too
			Cookie[] cookies = httpRequest.getCookies();
			if (cookies != null) {
				for (Cookie c : cookies) {
					if (c.getName().equals(DBLoader.getSessionIdKey())) {
						c.setValue(session.getId());
						c.setDomain(customDomainForCookie);
						httpResponse.addCookie(c);
					}
				}
			}
		}

		// an address outside the application that the subclass names, else the
		// login path in this application, which IdpSSOServlet or SpSSOServlet
		// answers
		String redirectUrl = getLoginUrl();
		if (redirectUrl == null) {
			redirectUrl = fullUrl.substring(0, fullUrl.indexOf(contextPath) + contextPath.length()) + getLoginPath();
		}
		httpResponse.setHeader("redirect", WebUtility.responseHeaderValue(redirectUrl));
		if (addLocation) {
			httpResponse.setHeader("location", WebUtility.responseHeaderValue(redirectUrl));
		}
		httpResponse.sendError(302, "Redirect required");
	}

}
