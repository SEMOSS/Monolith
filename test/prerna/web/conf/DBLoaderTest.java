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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.apache.logging.log4j.ThreadContext;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import prerna.engine.api.IRDBMSEngine;
import prerna.masterdatabase.utility.MasterDatabaseUtility;
import prerna.reactor.scheduler.SchedulerFactorySingleton;
import prerna.remoteviewer.service.RemoteBrowserSessionManager;
import prerna.util.Constants;
import prerna.util.SystemEngineRegistry;

class DBLoaderTest {

	@Test
	void reportsTheDefaultsBeforeTheContextStarts() {
		assertEquals("JSESSIONID", DBLoader.getSessionIdKey());
		assertFalse(DBLoader.useLogoutPage());
		assertNull(DBLoader.getCustomLogoutUrl());
		assertFalse(DBLoader.isStartupComplete(), "readiness stays false until a full startup finishes");
		assertTrue(DBLoader.isStartupSuccess(), "startup counts as healthy until a required check fails");
	}

	@Test
	void runsHeadlessOnceLoaded() {
		DBLoader.getSessionIdKey();

		assertEquals("true", System.getProperty("java.awt.headless"));
		assertEquals("true", System.getProperty("log4j2.isThreadContextMapInheritable"));
	}

	@Test
	void closesEveryLoadedSystemDatabaseButTheSchedulerAndAuditLogsOnesOnShutdown() throws IOException {
		Set<String> systemEngineIds = SystemEngineRegistry.getSystemEngineIds();
		// The prompt database is left unloaded, so the registry finds nothing for it
		Map<String, IRDBMSEngine> loaded = new HashMap<>();
		for (String id : systemEngineIds) {
			if (!Constants.PROMPT_DB.equals(id)) {
				loaded.put(id, mock(IRDBMSEngine.class));
			}
		}

		try (MockedStatic<SystemEngineRegistry> registry = mockStatic(SystemEngineRegistry.class);
				MockedStatic<MasterDatabaseUtility> master = mockStatic(MasterDatabaseUtility.class);
				MockedStatic<SchedulerFactorySingleton> scheduler = mockStatic(SchedulerFactorySingleton.class);
				MockedStatic<RemoteBrowserSessionManager> browserSessions = mockStatic(
						RemoteBrowserSessionManager.class)) {
			registry.when(SystemEngineRegistry::getSystemEngineIds).thenReturn(systemEngineIds);
			loaded.forEach(
					(id, engine) -> registry.when(() -> SystemEngineRegistry.getSystemEngine(id)).thenReturn(engine));
			master.when(MasterDatabaseUtility::getAllDatabaseIds).thenReturn(List.of());
			scheduler.when(SchedulerFactorySingleton::isInit).thenReturn(false);
			browserSessions.when(RemoteBrowserSessionManager::getInstance)
					.thenReturn(mock(RemoteBrowserSessionManager.class));

			new DBLoader().contextDestroyed(null);
		} finally {
			ThreadContext.clearMap();
		}

		for (Map.Entry<String, IRDBMSEngine> entry : loaded.entrySet()) {
			String id = entry.getKey();
			if (Constants.SCHEDULER_DB.equals(id) || Constants.AUDIT_LOGS_DB.equals(id)) {
				verify(entry.getValue(), never()).close();
			} else {
				verify(entry.getValue()).close();
			}
		}
	}
}
