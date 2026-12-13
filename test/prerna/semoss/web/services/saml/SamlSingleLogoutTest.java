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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedConstruction;
import org.mockito.MockedStatic;

import com.sun.identity.saml2.assertion.NameID;
import com.sun.identity.saml2.common.SAML2Constants;
import com.sun.identity.saml2.common.SAML2Exception;
import com.sun.identity.saml2.jaxb.metadata.EndpointType;
import com.sun.identity.saml2.jaxb.metadata.IDPSSODescriptorElement;
import com.sun.identity.saml2.jaxb.metadata.SPSSODescriptorElement;
import com.sun.identity.saml2.meta.SAML2MetaManager;
import com.sun.identity.saml2.profile.LogoutUtil;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import prerna.web.conf.util.SSOUtil;

class SamlSingleLogoutTest {

	private static final String IDP = "https://idp.example.com/openam";
	private static final String SP = "https://semoss.example.com/sp";
	private static final String SP_ALIAS = "/sp";
	private static final String IDP_LOGOUT = "https://idp.example.com/logout?SAMLRequest=abc";
	private static final SamlLogin LOGIN = new SamlLogin(IDP,
			"<saml:NameID xmlns:saml=\"urn:oasis:names:tc:SAML:2.0:assertion\">ada</saml:NameID>", "s-1");

	private static final EndpointType IDP_REDIRECT = endpoint(SAML2Constants.HTTP_REDIRECT, IDP + "/logout");
	private static final EndpointType IDP_POST = endpoint(SAML2Constants.HTTP_POST, IDP + "/logout");
	private static final EndpointType SP_REDIRECT = endpoint(SAML2Constants.HTTP_REDIRECT,
			"https://semoss.example.com/Monolith/saml/logout");
	private static final EndpointType SP_POST = endpoint(SAML2Constants.HTTP_POST,
			"https://semoss.example.com/Monolith/saml/logout");
	private static final EndpointType SP_STOCK = endpoint(SAML2Constants.HTTP_REDIRECT,
			"https://semoss.example.com/Monolith/fedletSloRedirect");

	private final HttpServletRequest request = mock(HttpServletRequest.class);
	private final HttpServletResponse response = mock(HttpServletResponse.class);

	@Test
	void asksTheIdentityProviderToSignTheLoginOut() throws Exception {
		try (Statics statics = new Statics(List.of(IDP_POST, IDP_REDIRECT), List.of(SP_STOCK, SP_REDIRECT))) {
			assertEquals(IDP_LOGOUT, statics.logoutUrl(session(LOGIN)));

			ArgumentCaptor<NameID> nameId = ArgumentCaptor.forClass(NameID.class);
			statics.logout.verify(() -> LogoutUtil.doLogout(eq(SP_ALIAS), eq(IDP), eq(List.of(IDP_POST, IDP_REDIRECT)),
					isNull(), eq(SAML2Constants.HTTP_REDIRECT), isNull(), eq("s-1"), nameId.capture(), eq(request),
					any(), eq(Map.of(SAML2Constants.ROLE, SAML2Constants.SP_ROLE)), isNull()));
			assertEquals("ada", nameId.getValue().getValue());
			// the caller still has the answer to write
			verifyNoInteractions(response);
		}
	}

	@Test
	void hasNoAddressWithoutASamlLogin() throws Exception {
		try (Statics statics = new Statics(List.of(IDP_REDIRECT), List.of(SP_REDIRECT))) {
			assertNull(statics.logoutUrl(null));
			assertNull(statics.logoutUrl(session(null)));
			statics.logout.verifyNoInteractions();
		}
	}

	@Test
	void hasNoAddressWhileSamlIsNotSetUp() throws Exception {
		try (Statics statics = new Statics(List.of(IDP_REDIRECT), List.of(SP_REDIRECT))) {
			when(statics.util.isConfigured()).thenReturn(false);

			assertNull(statics.logoutUrl(session(LOGIN)));
			statics.logout.verifyNoInteractions();
		}
	}

	@Test
	void hasNoAddressUnlessBothSidesTakePart() throws Exception {
		List<List<EndpointType>> idpSides = List.of(List.of(), List.of(IDP_POST));
		for (List<EndpointType> idp : idpSides) {
			try (Statics statics = new Statics(idp, List.of(SP_REDIRECT))) {
				assertNull(statics.logoutUrl(session(LOGIN)));
				statics.logout.verifyNoInteractions();
			}
		}
		List<List<EndpointType>> spSides = List.of(List.of(), List.of(SP_POST), List.of(SP_STOCK));
		for (List<EndpointType> sp : spSides) {
			try (Statics statics = new Statics(List.of(IDP_REDIRECT), sp)) {
				assertNull(statics.logoutUrl(session(LOGIN)));
				statics.logout.verifyNoInteractions();
			}
		}
	}

	@Test
	void hasNoAddressWhenTheMetadataNamesNeitherSide() throws Exception {
		try (Statics statics = new Statics(null, null)) {
			assertNull(statics.logoutUrl(session(LOGIN)));
			statics.logout.verifyNoInteractions();
		}
	}

	@Test
	void stillSignsOutHereWhenTheRequestCannotBeBuilt() throws Exception {
		try (Statics statics = new Statics(List.of(IDP_REDIRECT), List.of(SP_REDIRECT))) {
			statics.failure = new SAML2Exception("no signing key");

			assertNull(statics.logoutUrl(session(LOGIN)));
		}
	}

	private static EndpointType endpoint(String binding, String location) {
		EndpointType endpoint = mock(EndpointType.class);
		when(endpoint.getBinding()).thenReturn(binding);
		when(endpoint.getLocation()).thenReturn(location);
		return endpoint;
	}

	private static HttpSession session(SamlLogin login) {
		HttpSession session = mock(HttpSession.class);
		when(session.getAttribute("SAML_LOGIN")).thenReturn(login);
		return session;
	}

	/**
	 * The federation library: the two sides' metadata, and the logout request,
	 * which it answers with a redirect. A side that is null has no metadata.
	 */
	private final class Statics implements AutoCloseable {

		private final SSOUtil util = mock(SSOUtil.class);
		private final MockedStatic<SSOUtil> sso = mockStatic(SSOUtil.class);
		private final MockedStatic<LogoutUtil> logout = mockStatic(LogoutUtil.class);
		private final MockedConstruction<SAML2MetaManager> managers;
		private SAML2Exception failure;

		private Statics(List<EndpointType> idpServices, List<EndpointType> spServices) {
			when(util.isConfigured()).thenReturn(true);
			when(util.getSSOMap()).thenReturn(Map.of("metaAlias", SP_ALIAS));
			sso.when(SSOUtil::getInstance).thenReturn(util);

			IDPSSODescriptorElement idp = idpServices == null ? null : mock(IDPSSODescriptorElement.class);
			if (idp != null) {
				when(idp.getSingleLogoutService()).thenReturn(idpServices);
			}
			SPSSODescriptorElement sp = spServices == null ? null : mock(SPSSODescriptorElement.class);
			if (sp != null) {
				when(sp.getSingleLogoutService()).thenReturn(spServices);
			}
			managers = mockConstruction(SAML2MetaManager.class, (manager, context) -> {
				when(manager.getEntityByMetaAlias(SP_ALIAS)).thenReturn(SP);
				when(manager.getIDPSSODescriptor("/", IDP)).thenReturn(idp);
				when(manager.getSPSSODescriptor("/", SP)).thenReturn(sp);
			});

			logout.when(() -> LogoutUtil.doLogout(any(), any(), anyList(), any(), any(), any(), any(), any(), any(),
					any(), any(), any())).thenAnswer(inv -> {
						if (failure != null) {
							throw failure;
						}
						inv.getArgument(9, HttpServletResponse.class).sendRedirect(IDP_LOGOUT);
						return null;
					});
		}

		private String logoutUrl(HttpSession session) {
			return SamlSingleLogout.getIdentityProviderLogoutUrl(session, request, response);
		}

		@Override
		public void close() {
			managers.close();
			logout.close();
			sso.close();
		}
	}

}
