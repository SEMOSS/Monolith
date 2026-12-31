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
package prerna.websocket;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class AppLogStreamerTest {

	private static final String HEADER = "[ERROR] 2026-12-07 10:00:01 a.B:2 [user=amy@x.com] boom";

	@Test
	void detectsEventHeadersAndContinuationLines() {
		assertTrue(AppLogStreamer.isRecordHeader(HEADER));
		assertTrue(AppLogStreamer.isRecordHeader("[INFO ] 2026-12-07 10:00:01 a.B:2 [user=x] ok"));
		assertFalse(AppLogStreamer.isRecordHeader("\tat a.B.run(B.java:2)"));
		assertFalse(AppLogStreamer.isRecordHeader("java.lang.IllegalStateException: x"));
	}

	@Test
	void anEventBelongsOnlyToTheSessionNamedInItsHeader() {
		String header = "[ERROR] 2026-12-07 10:00:01 a.B:2 [user=amy] [insight=i-9] [session=abc123] boom";
		assertTrue(AppLogStreamer.isFromSession(header, "abc123"));
		assertFalse(AppLogStreamer.isFromSession(header, "zzz"));
		assertFalse(AppLogStreamer.isFromSession(header, null));
		assertFalse(AppLogStreamer.isFromSession(header, ""));
		assertFalse(AppLogStreamer.isFromSession("[ERROR] 2026-12-07 a.B:2 [user=amy] untagged", "abc123"));
		// a session id quoted in the message must not count
		assertFalse(AppLogStreamer.isFromSession(
				"[ERROR] 2026-12-07 a.B:2 [user=u] [insight=i] [session=other] saw [session=abc123]", "abc123"));
	}
}
