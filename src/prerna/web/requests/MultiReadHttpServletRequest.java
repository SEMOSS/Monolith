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
package prerna.web.requests;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.net.URLDecoder;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.apache.commons.io.IOUtils;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import prerna.util.ValueUtils;

/**
 * A request whose body can be read more than once: the first read keeps the
 * body in memory, and every later read starts again from its first byte. The
 * parameters of a form body are read from that copy, together with the query
 * string, so reading the body does not lose them.
 */
public class MultiReadHttpServletRequest extends HttpServletRequestWrapper {

	private static final Logger classLogger = LogManager.getLogger(MultiReadHttpServletRequest.class);

	private static final String FORM_CONTENT_TYPE = "application/x-www-form-urlencoded";

	private ByteArrayOutputStream cachedBytes;
	private Map<String, String[]> parameterMap;

	public MultiReadHttpServletRequest(HttpServletRequest request) {
		super(request);
	}

	@Override
	public ServletInputStream getInputStream() throws IOException {
		if (cachedBytes == null) {
			cacheInputStream();
		}

		return new CachedServletInputStream();
	}

	@Override
	public BufferedReader getReader() throws IOException {
		return new BufferedReader(new InputStreamReader(getInputStream(), bodyCharset()));
	}

	private void cacheInputStream() throws IOException {
		// Cache the inputstream in order to read it multiple times
		cachedBytes = new ByteArrayOutputStream();
		IOUtils.copy(super.getInputStream(), cachedBytes);
	}

	@Override
	public String getParameter(String name) {
		String[] values = parameters().get(name);
		return values == null || values.length == 0 ? null : values[0];
	}

	@Override
	public Map<String, String[]> getParameterMap() {
		return parameters();
	}

	@Override
	public Enumeration<String> getParameterNames() {
		return Collections.enumeration(parameters().keySet());
	}

	@Override
	public String[] getParameterValues(String name) {
		return parameters().get(name);
	}

	/**
	 * Reads the request's parameters once. A form body is read from the cached
	 * body, after the query string, so a name in both keeps the query string's
	 * values first; any other request uses the wrapped request's parameters.
	 *
	 * @return the parameters by name
	 */
	private Map<String, String[]> parameters() {
		if (this.parameterMap == null) {
			if (hasFormBody()) {
				Map<String, List<String>> values = new LinkedHashMap<>();
				addPairs(values, getQueryString());
				addPairs(values, new String(cachedBody(), bodyCharset()));
				Map<String, String[]> params = new LinkedHashMap<>();
				values.forEach((name, list) -> params.put(name, list.toArray(String[]::new)));
				this.parameterMap = Collections.unmodifiableMap(params);
			} else {
				this.parameterMap = super.getParameterMap();
			}
		}
		return this.parameterMap;
	}

	private boolean hasFormBody() {
		String contentType = getContentType();
		return contentType != null && contentType.toLowerCase(Locale.ROOT).startsWith(FORM_CONTENT_TYPE);
	}

	private byte[] cachedBody() {
		try {
			if (cachedBytes == null) {
				cacheInputStream();
			}
			return cachedBytes.toByteArray();
		} catch (IOException e) {
			throw new UncheckedIOException("Failed to read the request body", e);
		}
	}

	/**
	 * Adds each name=value pair of URL encoded text to the values by name. A name
	 * with no = gets an empty value, and a pair that is not valid URL encoding is
	 * skipped, as the servlet container does.
	 *
	 * @param values the values by name, in the order they are read
	 * @param text   the query string or form body, or null
	 */
	private void addPairs(Map<String, List<String>> values, String text) {
		if (ValueUtils.isBlank(text)) {
			return;
		}
		Charset charset = bodyCharset();
		for (String pair : text.split("&")) {
			if (pair.isEmpty()) {
				continue;
			}
			int equals = pair.indexOf('=');
			try {
				String name = URLDecoder.decode(equals < 0 ? pair : pair.substring(0, equals), charset);
				String value = equals < 0 ? "" : URLDecoder.decode(pair.substring(equals + 1), charset);
				values.computeIfAbsent(name, key -> new ArrayList<>()).add(value);
			} catch (IllegalArgumentException e) {
				classLogger.debug("Skipped a request parameter that is not valid URL encoding", e);
			}
		}
	}

	private Charset bodyCharset() {
		String encoding = getCharacterEncoding();
		if (ValueUtils.isBlank(encoding)) {
			return StandardCharsets.UTF_8;
		}
		try {
			return Charset.forName(encoding);
		} catch (IllegalArgumentException e) {
			classLogger.debug("Read the request body as UTF-8 in place of the unknown encoding {}", encoding);
			return StandardCharsets.UTF_8;
		}
	}

	/* An inputstream which reads the cached request body */
	public class CachedServletInputStream extends ServletInputStream {

		private ByteArrayInputStream input;

		public CachedServletInputStream() {
			/* create a new input stream from the cached request body */
			input = new ByteArrayInputStream(cachedBytes.toByteArray());
		}

		@Override
		public int read() throws IOException {
			return input.read();
		}

		@Override
		public boolean isFinished() {
			return input.available() == 0;
		}

		@Override
		public boolean isReady() {
			// the body is in memory, so a read never waits
			return true;
		}

		@Override
		public void setReadListener(ReadListener readListener) {
			// the body is in memory and read without a listener
		}
	}
}
