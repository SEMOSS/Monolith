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

import java.util.Map;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import jakarta.servlet.http.HttpSession;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.StreamingOutput;
import prerna.sablecc2.PixelStreamUtility;
import prerna.sablecc2.comm.PixelJobManager;
import prerna.sablecc2.comm.PixelJobRunner;
import prerna.sablecc2.comm.PixelJobStatus;
import prerna.util.Constants;
import prerna.web.services.util.WebUtility;

/** Claims a completed async Pixel result for the session that started it. */
final class AsyncPixelResults {

	private static final Logger LOGGER = LogManager.getLogger(AsyncPixelResults.class);

	private AsyncPixelResults() {
	}

	static StreamingOutput take(HttpSession session, String jobId) {
		if (session.getAttribute(jobId) == null) {
			LOGGER.warn("Result requested for jobId '{}' which does not exist in the session", jobId);
			return WebUtility.getSO("NULL");
		}
		PixelJobManager jobs = PixelJobManager.getManager();
		PixelJobRunner jobRunner = jobs.getJob(jobId);
		if (jobRunner == null) {
			session.removeAttribute(jobId);
			return WebUtility.getSO("NULL");
		}

		synchronized (jobRunner) {
			PixelJobStatus status = jobRunner.getPixelJobStatus();
			if (session.getAttribute(jobId) == null) {
				return WebUtility.getSO("NULL");
			}
			if (status == PixelJobStatus.CANCELED) {
				session.removeAttribute(jobId);
				return WebUtility.getSO("NULL");
			}
			if (status != PixelJobStatus.PROGRESS_COMPLETE && status != PixelJobStatus.COMPLETE
					&& status != PixelJobStatus.ERROR) {
				throw new WebApplicationException(WebUtility.getResponse(
						Map.of(Constants.ERROR_MESSAGE, "Pixel job is still running"), 409));
			}

			session.removeAttribute(jobId);
			try {
				return PixelStreamUtility.collectPixelData(jobs.getOutput(jobId), jobRunner);
			} finally {
				jobs.clearJob(jobId);
				jobs.removeJob(jobId);
			}
		}
	}
}
