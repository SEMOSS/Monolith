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

import jakarta.servlet.FilterConfig;
import jakarta.servlet.ServletException;
import prerna.semoss.web.services.saml.IdpSSOServlet;
import prerna.util.ValueUtils;

/**
 * Sends everyone who is not signed in to SAML at the {@code loginPath} init
 * param, or at {@link IdpSSOServlet#PATH} when it is not set. Its
 * {@code loginUrl} init param, when set, is an address outside the application
 * that the browser is sent to instead.
 *
 * @deprecated declare {@link IdpSamlFilter} or {@link SpSamlFilter} in web.xml,
 *             each with its login path built in. This class keeps a web.xml
 *             that names it working.
 */
@Deprecated
public class SSOFilter extends AbstractSamlFilter {

	private static final String LOGIN_PATH = "loginPath";
	private static final String LOGIN_URL = "loginUrl";

	private String loginPath;
	private String loginUrl;

	@Deprecated
	@Override
	public void init(FilterConfig filterConfig) throws ServletException {
		String configured = ValueUtils.trimToNull(filterConfig.getInitParameter(LOGIN_PATH));
		loginPath = configured != null ? configured : IdpSSOServlet.PATH;
		loginUrl = ValueUtils.trimToNull(filterConfig.getInitParameter(LOGIN_URL));
		super.init(filterConfig);
	}

	@Deprecated
	@Override
	protected String getLoginPath() {
		return loginPath;
	}

	@Deprecated
	@Override
	protected String getLoginUrl() {
		return loginUrl;
	}

}
