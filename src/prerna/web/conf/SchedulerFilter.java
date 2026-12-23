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

import java.io.IOException;
import java.util.UUID;

import org.apache.logging.log4j.CloseableThreadContext;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.FilterConfig;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import prerna.auth.AccessToken;
import prerna.auth.AuthProvider;
import prerna.auth.User;
import prerna.logging.SemossLogUtils;
import prerna.reactor.scheduler.SchedulerDatabaseUtility;
import prerna.rpa.config.JobConfigKeys;
import prerna.web.services.util.WebUtility;

public class SchedulerFilter implements Filter {

	private static final Logger classLogger = LogManager.getLogger(SchedulerFilter.class);

	@Override
	public void doFilter(ServletRequest arg0, ServletResponse arg1, FilterChain arg2)
			throws IOException, ServletException {
		HttpServletRequest request = (HttpServletRequest) arg0;

		String execId = request.getParameter(JobConfigKeys.EXEC_ID);
		String jobId = request.getParameter(JobConfigKeys.JOB_ID);
		String jobGroup = request.getParameter(JobConfigKeys.JOB_GROUP);

		// make sure the request is valid
		String[] jobInfo = SchedulerDatabaseUtility.executionIdExists(execId);
		if (jobInfo == null) {
			// error
			classLogger.info("Could not find the scheduler execution id");
			return;
		}
		if (!jobInfo[0].equals(jobId) || !jobInfo[1].equals(jobGroup)) {
			// error
			classLogger.info("Found scheduler execution id but could not match to details");
			return;
		}

		// every line the request logs from here on names the job it runs, and the
		// thread carries the job no further than this request
		try (CloseableThreadContext.Instance jobLogContext = CloseableThreadContext.put(SemossLogUtils.SCHEDULED_JOB_ID,
				jobId)) {
			HttpSession session = request.getSession(true);
			String userAccess = request.getParameter(JobConfigKeys.USER_ACCESS);
			// Add user info to the insight
			User user = new User();
			String[] accessPairs = userAccess.split(",");
			for (String accessPair : accessPairs) {
				String[] providerAndId = accessPair.split(":", 2);

				// Get the auth provider
				AuthProvider provider = AuthProvider.valueOf(providerAndId[0]);

				// Get the id
				String id = providerAndId[1];

				// Create the access token
				AccessToken token = new AccessToken();
				token.setProvider(provider);
				token.setId(id);
				token.setName("scheduler_" + UUID.randomUUID());
				user.setAccessToken(token);
			}
			// signs the session and this thread in, so the lines name the user too
			WebUtility.setSessionUser(session, user);

			// clean up the table
			SchedulerDatabaseUtility.removeExecutionId(execId);

			// continue
			arg2.doFilter(arg0, arg1);
		}
	}

	@Override
	public void destroy() {
		// TODO Auto-generated method stub

	}

	@Override
	public void init(FilterConfig filterConfig) throws ServletException {
		// TODO Auto-generated method stub

	}

}
