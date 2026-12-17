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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.InOrder;
import org.mockito.MockedStatic;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import prerna.web.conf.AbstractSamlFilter;
import prerna.web.conf.DBLoader;
import prerna.web.conf.UserSessionLoader;

class LogoutUtilityTest {

	private MockedStatic<DBLoader> loader;
	private MockedStatic<AbstractSamlFilter> sso;

	@BeforeEach
	void mockSettings() {
		loader = mockStatic(DBLoader.class);
		sso = mockStatic(AbstractSamlFilter.class);
	}

	@AfterEach
	void restoreSettings() {
		sso.close();
		loader.close();
	}

	private static HttpServletRequest request(String scheme, int port) {
		HttpServletRequest request = mock(HttpServletRequest.class);
		when(request.getScheme()).thenReturn(scheme);
		when(request.getServerName()).thenReturn("semoss.example.com");
		when(request.getServerPort()).thenReturn(port);
		when(request.getContextPath()).thenReturn("/Monolith");
		return request;
	}

	@Test
	void endsOnTheLoginPageUnlessSetOtherwise() {
		assertNull(LogoutUtility.getLogoutPageUrl(request("https", 443)));

		loader.when(DBLoader::getCustomLogoutUrl).thenReturn("");
		assertNull(LogoutUtility.getLogoutPageUrl(request("https", 443)));
	}

	@Test
	void endsOnTheCustomLogoutUrlFirst() {
		loader.when(DBLoader::getCustomLogoutUrl).thenReturn("https://sso.example.com/out");
		loader.when(DBLoader::useLogoutPage).thenReturn(true);
		sso.when(AbstractSamlFilter::isActive).thenReturn(true);

		assertEquals("https://sso.example.com/out", LogoutUtility.getLogoutPageUrl(request("https", 443)));
	}

	@Test
	void endsOnTheLogoutPageWhenItIsTurnedOn() {
		loader.when(DBLoader::useLogoutPage).thenReturn(true);

		assertEquals("https://semoss.example.com/Monolith/logout/",
				LogoutUtility.getLogoutPageUrl(request("https", 443)));
	}

	@Test
	void endsOnTheLogoutPageWhenTheLoginPageSignsTheUserInAgain() {
		sso.when(AbstractSamlFilter::isActive).thenReturn(true);

		assertEquals("https://semoss.example.com/Monolith/logout/",
				LogoutUtility.getLogoutPageUrl(request("https", 443)));
	}

	@ParameterizedTest
	@CsvSource({ "http,80,http://semoss.example.com/Monolith/logout/",
			"http,8080,http://semoss.example.com:8080/Monolith/logout/",
			"https,8443,https://semoss.example.com:8443/Monolith/logout/" })
	void namesThePortUnlessItIsTheUsualOne(String scheme, int port, String expected) {
		loader.when(DBLoader::useLogoutPage).thenReturn(true);

		assertEquals(expected, LogoutUtility.getLogoutPageUrl(request(scheme, port)));
	}

	@Test
	void refusesAnAddressThatIsNotHttp() {
		loader.when(DBLoader::useLogoutPage).thenReturn(true);

		assertThrows(IllegalArgumentException.class, () -> LogoutUtility.getLogoutPageUrl(request("javascript", 80)));
	}

	@Test
	void endsASessionAsALogout() {
		HttpSession session = mock(HttpSession.class);
		HttpServletRequest request = request("https", 443);
		when(request.getRemoteAddr()).thenReturn("10.0.0.1");

		LogoutUtility.endSession(session, request);

		// the tracking reads both while the session closes
		InOrder order = inOrder(session);
		order.verify(session).setAttribute(UserSessionLoader.IS_USER_LOGOUT, true);
		order.verify(session).setAttribute(UserSessionLoader.USER_LOGOUT_IP_ADDR, "10.0.0.1");
		order.verify(session).invalidate();
	}

}
