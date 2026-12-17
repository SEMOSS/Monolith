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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import jakarta.servlet.FilterConfig;
import prerna.semoss.web.services.saml.IdpSSOServlet;

class SSOFilterTest {

	private SSOFilter filter;

	@AfterEach
	void stopFilter() {
		if (filter != null) {
			filter.destroy();
		}
	}

	private SSOFilter start(Map<String, String> params) throws Exception {
		FilterConfig config = mock(FilterConfig.class);
		params.forEach((k, v) -> when(config.getInitParameter(k)).thenReturn(v));
		filter = new SSOFilter();
		filter.init(config);
		return filter;
	}

	@Test
	void usesTheConfiguredLoginPath() throws Exception {
		assertEquals("/samlSPLogin/", start(Map.of("loginPath", " /samlSPLogin/ ")).getLoginPath());
	}

	@Test
	void usesTheConfiguredLoginUrl() throws Exception {
		assertEquals("https://idp.example/login",
				start(Map.of("loginUrl", " https://idp.example/login ")).getLoginUrl());
	}

	@Test
	void usesIdpSSOServletWithoutOne() throws Exception {
		assertEquals(IdpSSOServlet.PATH, start(Map.of()).getLoginPath());
		stopFilter();
		assertEquals(IdpSSOServlet.PATH, start(Map.of("loginPath", " ")).getLoginPath());
	}
}
