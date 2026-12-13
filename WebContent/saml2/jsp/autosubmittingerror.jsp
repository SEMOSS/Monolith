<%--
   Posts a SAML error to the error page the federation settings name.

   The federation library forwards here when that page is a full URL. It sets
   the address, the error code, the message and the status as request
   attributes.
--%><%@ page language="java" contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" session="false"
	import="org.owasp.encoder.Encode"
%><%!
	private static String attribute(jakarta.servlet.http.HttpServletRequest request, String name) {
		return Encode.forHtmlAttribute(String.valueOf(request.getAttribute(name)));
	}
%><%
	// there is nothing to post when a browser opens this page itself
	if (request.getAttribute("ERROR_URL") == null) {
		response.sendError(HttpServletResponse.SC_NOT_FOUND);
		return;
	}
%><!DOCTYPE html>
<html lang="en" xml:lang="en">
	<head>
		<title>SAML</title>
	</head>
	<body onload="document.forms[0].submit()">
		<form method="post" action="<%= attribute(request, "ERROR_URL") %>">
			<input type="hidden" name="<%= attribute(request, "ERROR_CODE_NAME") %>" value="<%= attribute(request, "ERROR_CODE") %>">
			<input type="hidden" name="<%= attribute(request, "ERROR_MESSAGE_NAME") %>" value="<%= attribute(request, "ERROR_MESSAGE") %>">
			<input type="hidden" name="<%= attribute(request, "HTTP_STATUS_CODE_NAME") %>" value="<%= attribute(request, "HTTP_STATUS_CODE") %>">
			<noscript>
				<button type="submit">Continue</button>
			</noscript>
		</form>
	</body>
</html>
