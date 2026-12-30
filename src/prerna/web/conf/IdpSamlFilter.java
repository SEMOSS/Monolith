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
 * Sends everyone who is not signed in to {@link IdpSSOServlet}, which has the
 * identity provider start the login through its idpssoinit endpoint.
 *
 * <p>
 * Its {@code loginUrl} init param, when set, is an identity provider's own
 * address for starting a login, which the filter sends the browser to in place
 * of {@link IdpSSOServlet}. It serves an identity provider that publishes such
 * an address for the logins it starts.
 */
public class IdpSamlFilter extends AbstractSamlFilter {

	private static final String LOGIN_URL = "loginUrl";

	private String loginUrl;

	@Override
	public void init(FilterConfig filterConfig) throws ServletException {
		loginUrl = ValueUtils.trimToNull(filterConfig.getInitParameter(LOGIN_URL));
		super.init(filterConfig);
	}

	@Override
	protected String getLoginPath() {
		return IdpSSOServlet.PATH;
	}

	@Override
	protected String getLoginUrl() {
		return loginUrl;
	}

}
