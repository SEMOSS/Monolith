<%--
   Posts a SAML message to the identity provider.

   The federation library forwards here when the identity provider takes its
   messages as an HTTP-POST. It sets the address, the message and the relay
   state as request attributes, each already encoded for an HTML attribute.
--%><%@ page language="java" contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" session="false"
%><%
	// there is nothing to post when a browser opens this page itself
	if (request.getAttribute("TARGET_URL") == null) {
		response.sendError(HttpServletResponse.SC_NOT_FOUND);
		return;
	}
%><!DOCTYPE html>
<html lang="en" xml:lang="en">
	<head>
		<title>SAML</title>
	</head>
	<body onload="document.forms[0].submit()">
		<form method="post" action="${requestScope.TARGET_URL}">
			<input type="hidden" name="${requestScope.SAML_MESSAGE_NAME}" value="${requestScope.SAML_MESSAGE_VALUE}">
<% if (request.getAttribute("RELAY_STATE_NAME") != null && request.getAttribute("RELAY_STATE_VALUE") != null) { %>
			<input type="hidden" name="${requestScope.RELAY_STATE_NAME}" value="${requestScope.RELAY_STATE_VALUE}">
<% } %>
			<noscript>
				<button type="submit">Continue</button>
			</noscript>
		</form>
	</body>
</html>
