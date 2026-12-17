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
package prerna.semoss.web.services.local;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.MultivaluedHashMap;
import jakarta.ws.rs.core.StreamingOutput;
import prerna.sablecc2.PixelRunner;
import prerna.sablecc2.PixelStreamUtility;
import prerna.sablecc2.comm.PixelJobManager;
import prerna.sablecc2.comm.PixelJobRunner;
import prerna.sablecc2.comm.PixelJobStatus;

class AsyncPixelResultsTest {

	private static final String JOB_ID = "job-1";

	private final HttpSession session = mock(HttpSession.class);
	private final PixelJobManager jobs = mock(PixelJobManager.class);
	private final PixelJobRunner job = mock(PixelJobRunner.class);

	@Test
	void resultIsNullForAJobTheSessionDidNotStart() throws Exception {
		ByteArrayOutputStream result = new ByteArrayOutputStream();
		requestResult().write(result);

		assertEquals("\"NULL\"", result.toString(StandardCharsets.UTF_8));
	}

	@Test
	void resultStreamsTheOutputAndForgetsTheCompletedJob() {
		when(session.getAttribute(JOB_ID)).thenReturn("TRUE");
		when(jobs.getJob(JOB_ID)).thenReturn(job);
		when(job.getPixelJobStatus()).thenReturn(PixelJobStatus.PROGRESS_COMPLETE);
		PixelRunner pixelRunner = mock(PixelRunner.class);
		when(jobs.getOutput(JOB_ID)).thenReturn(pixelRunner);
		StreamingOutput stream = out -> {};
		try (var manager = mockStatic(PixelJobManager.class);
				var streams = mockStatic(PixelStreamUtility.class)) {
			manager.when(PixelJobManager::getManager).thenReturn(jobs);
			streams.when(() -> PixelStreamUtility.collectPixelData(pixelRunner, job)).thenReturn(stream);

			assertSame(stream, requestResult());
			verify(session).removeAttribute(JOB_ID);
			verify(jobs).clearJob(JOB_ID);
			verify(jobs).removeJob(JOB_ID);
		}
	}

	@Test
	void resultLeavesARunningJobAvailableForRetry() {
		when(session.getAttribute(JOB_ID)).thenReturn("TRUE");
		when(jobs.getJob(JOB_ID)).thenReturn(job);
		when(job.getPixelJobStatus()).thenReturn(PixelJobStatus.IN_PROGRESS);
		try (var manager = mockStatic(PixelJobManager.class)) {
			manager.when(PixelJobManager::getManager).thenReturn(jobs);

			WebApplicationException error = assertThrows(WebApplicationException.class, this::requestResult);

			assertEquals(409, error.getResponse().getStatus());
			verify(session, never()).removeAttribute(JOB_ID);
			verify(jobs, never()).clearJob(JOB_ID);
			verify(jobs, never()).removeJob(JOB_ID);
		}
	}

	@Test
	void readingACanceledResultClearsTheSessionMarker() throws Exception {
		when(session.getAttribute(JOB_ID)).thenReturn("TRUE");
		when(jobs.getJob(JOB_ID)).thenReturn(job);
		when(job.getPixelJobStatus()).thenReturn(PixelJobStatus.CANCELED);
		try (var manager = mockStatic(PixelJobManager.class)) {
			manager.when(PixelJobManager::getManager).thenReturn(jobs);

			var result = new ByteArrayOutputStream();
			requestResult().write(result);

			assertEquals("\"NULL\"", result.toString(StandardCharsets.UTF_8));
			verify(session).removeAttribute(JOB_ID);
			verify(jobs, never()).removeJob(JOB_ID);
		}
	}

	private StreamingOutput requestResult() {
		HttpServletRequest request = mock(HttpServletRequest.class);
		when(request.getSession(true)).thenReturn(session);
		var form = new MultivaluedHashMap<String, String>();
		form.add("jobId", JOB_ID);
		return new NameServer().result(form, request);
	}
}
