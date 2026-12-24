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
package prerna.semoss.web.services.config;

import java.lang.annotation.Annotation;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.annotation.security.PermitAll;
import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.HttpMethod;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.Application;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.NewCookie;
import jakarta.ws.rs.core.Response;
import prerna.auth.AccessPermissionEnum;
import prerna.auth.AuthProvider;
import prerna.auth.PasswordRequirements;
import prerna.auth.User;
import prerna.auth.utils.AbstractSecurityUtils;
import prerna.auth.utils.CatalogAdminSettings;
import prerna.auth.utils.CatalogAdminSettings.Operation;
import prerna.auth.utils.CatalogAdminSettings.Resource;
import prerna.auth.utils.SecurityAdminUtils;
import prerna.auth.utils.SecurityEngineUtils;
import prerna.auth.utils.SecurityInsightUtils;
import prerna.auth.utils.SecurityProjectUtils;
import prerna.auth.utils.SecurityUserUtils;
import prerna.date.SemossDate;
import prerna.ds.py.PyUtils;
import prerna.io.connector.ConnectorScopeAccess;
import prerna.io.connector.ms.MicrosoftGraphUserLookup;
import prerna.reactor.cluster.VersionReactor;
import prerna.semoss.web.services.local.ResourceUtility;
import prerna.theme.AdminThemeUtils;
import prerna.util.Constants;
import prerna.util.SocialPropertiesUtil;
import prerna.util.Utility;
import prerna.web.conf.DBLoader;
import prerna.web.services.util.WebUtility;

@Path("/config")
@PermitAll
public class ServerConfigurationResource {

	private static final Logger classLogger = LogManager.getLogger(ServerConfigurationResource.class);

	private static volatile Map<String, Object> config = null;

	/**
	 * Generate the configuration options for this instance Only need to make this
	 * once
	 * 
	 * @param request
	 * @return
	 */
	private static Map<String, Object> getConfig(@Context HttpServletRequest request) {
		User user = null;
		try {
			user = ResourceUtility.getUser(request);
		} catch (IllegalAccessException e) {
			// ignoring user here because it is okay to. This is for health checks or server
			// checks even when users havent been instantiated.
		}

		// The first call builds the shared part of the answer into config; every
		// call copies it and adds the values read for this request and user
		if (config != null) {
			return getConfiguration(request, user);
		}

		// make thread safe
		synchronized (ServerConfigurationResource.class) {
			// Checked again under the lock, so a thread that waited while another
			// thread built the map does not build it a second time
			if (config == null) {
				loadConfig();
			}
		}

		return getConfiguration(request, user);
	}

	private static void loadConfig() {
		Map<String, Object> loadConfig = new HashMap<>();

		// r enabled
		boolean useR = true;
		String useRStr = Utility.getDIHelperProperty(Constants.USE_R);
		if (useRStr != null) {
			useR = Boolean.parseBoolean(useRStr);
		}
		loadConfig.put("r", useR);

		// python enabled
		loadConfig.put("python", PyUtils.pyEnabled());

		// security is always enabled...
		loadConfig.put("security", true);
		// admin only for project actions
		loadConfig.put("adminOnlyProjectAdd", CatalogAdminSettings.adminOnly(Resource.PROJECT, Operation.ADD));
		loadConfig.put("adminOnlyProjectDelete", CatalogAdminSettings.adminOnly(Resource.PROJECT, Operation.DELETE));
		loadConfig.put("adminOnlyProjectAddAccess",
				CatalogAdminSettings.adminOnly(Resource.PROJECT, Operation.ADD_ACCESS));
		loadConfig.put("adminOnlyProjectSetPublic",
				CatalogAdminSettings.adminOnly(Resource.PROJECT, Operation.SET_PUBLIC));
		loadConfig.put("adminOnlyProjectSetDiscoverable",
				CatalogAdminSettings.adminOnly(Resource.PROJECT, Operation.SET_DISCOVERABLE));
		loadConfig.put("adminOnlyProjectExternalMcp", CatalogAdminSettings.adminOnlyExternalMcp());
		loadConfig.put("adminOnlyWorkspaceExternalAgent", CatalogAdminSettings.adminOnlyExternalAgent());
		loadConfig.put("adminOnlyWorkspaceAdd", CatalogAdminSettings.adminOnly(Resource.WORKSPACE, Operation.ADD));
		loadConfig.put("adminOnlyWorkspaceDelete",
				CatalogAdminSettings.adminOnly(Resource.WORKSPACE, Operation.DELETE));
		loadConfig.put("adminOnlyWorkspaceAddAccess",
				CatalogAdminSettings.adminOnly(Resource.WORKSPACE, Operation.ADD_ACCESS));
		loadConfig.put("adminOnlyWorkspaceSetPublic",
				CatalogAdminSettings.adminOnly(Resource.WORKSPACE, Operation.SET_PUBLIC));
		loadConfig.put("adminOnlyWorkspaceSetDiscoverable",
				CatalogAdminSettings.adminOnly(Resource.WORKSPACE, Operation.SET_DISCOVERABLE));
		loadConfig.put("adminOnlySkillAdd", CatalogAdminSettings.adminOnly(Resource.SKILL, Operation.ADD));
		loadConfig.put("adminOnlySkillDelete", CatalogAdminSettings.adminOnly(Resource.SKILL, Operation.DELETE));
		loadConfig.put("adminOnlySkillAddAccess", CatalogAdminSettings.adminOnly(Resource.SKILL, Operation.ADD_ACCESS));
		loadConfig.put("adminOnlySkillSetPublic", CatalogAdminSettings.adminOnly(Resource.SKILL, Operation.SET_PUBLIC));
		loadConfig.put("adminOnlySkillSetDiscoverable",
				CatalogAdminSettings.adminOnly(Resource.SKILL, Operation.SET_DISCOVERABLE));
		loadConfig.put("adminOnlyAutomationAdd", CatalogAdminSettings.adminOnly(Resource.AUTOMATION, Operation.ADD));
		loadConfig.put("adminOnlyAutomationDelete",
				CatalogAdminSettings.adminOnly(Resource.AUTOMATION, Operation.DELETE));
		loadConfig.put("adminOnlyAutomationAddAccess",
				CatalogAdminSettings.adminOnly(Resource.AUTOMATION, Operation.ADD_ACCESS));
		loadConfig.put("adminOnlyAutomationSetPublic",
				CatalogAdminSettings.adminOnly(Resource.AUTOMATION, Operation.SET_PUBLIC));
		loadConfig.put("adminOnlyAutomationSetDiscoverable",
				CatalogAdminSettings.adminOnly(Resource.AUTOMATION, Operation.SET_DISCOVERABLE));
		// admin only for engine actions
		loadConfig.put("adminOnlyDbAdd", CatalogAdminSettings.adminOnly(Resource.DATABASE, Operation.ADD));
		loadConfig.put("adminOnlyDbDelete", CatalogAdminSettings.adminOnly(Resource.DATABASE, Operation.DELETE));
		loadConfig.put("adminOnlyDbAddAccess", CatalogAdminSettings.adminOnly(Resource.DATABASE, Operation.ADD_ACCESS));
		loadConfig.put("adminOnlyDbSetPublic", CatalogAdminSettings.adminOnly(Resource.DATABASE, Operation.SET_PUBLIC));
		loadConfig.put("adminOnlyDbSetDiscoverable",
				CatalogAdminSettings.adminOnly(Resource.DATABASE, Operation.SET_DISCOVERABLE));
		loadConfig.put("adminOnlyModelAdd", CatalogAdminSettings.adminOnly(Resource.MODEL, Operation.ADD));
		loadConfig.put("adminOnlyModelDelete", CatalogAdminSettings.adminOnly(Resource.MODEL, Operation.DELETE));
		loadConfig.put("adminOnlyModelAddAccess", CatalogAdminSettings.adminOnly(Resource.MODEL, Operation.ADD_ACCESS));
		loadConfig.put("adminOnlyModelSetPublic", CatalogAdminSettings.adminOnly(Resource.MODEL, Operation.SET_PUBLIC));
		loadConfig.put("adminOnlyModelSetDiscoverable",
				CatalogAdminSettings.adminOnly(Resource.MODEL, Operation.SET_DISCOVERABLE));
		loadConfig.put("adminOnlyStorageAdd", CatalogAdminSettings.adminOnly(Resource.STORAGE, Operation.ADD));
		loadConfig.put("adminOnlyStorageDelete", CatalogAdminSettings.adminOnly(Resource.STORAGE, Operation.DELETE));
		loadConfig.put("adminOnlyStorageAddAccess",
				CatalogAdminSettings.adminOnly(Resource.STORAGE, Operation.ADD_ACCESS));
		loadConfig.put("adminOnlyStorageSetPublic",
				CatalogAdminSettings.adminOnly(Resource.STORAGE, Operation.SET_PUBLIC));
		loadConfig.put("adminOnlyStorageSetDiscoverable",
				CatalogAdminSettings.adminOnly(Resource.STORAGE, Operation.SET_DISCOVERABLE));
		loadConfig.put("adminOnlyVectorAdd", CatalogAdminSettings.adminOnly(Resource.VECTOR, Operation.ADD));
		loadConfig.put("adminOnlyVectorDelete", CatalogAdminSettings.adminOnly(Resource.VECTOR, Operation.DELETE));
		loadConfig.put("adminOnlyVectorAddAccess",
				CatalogAdminSettings.adminOnly(Resource.VECTOR, Operation.ADD_ACCESS));
		loadConfig.put("adminOnlyVectorSetPublic",
				CatalogAdminSettings.adminOnly(Resource.VECTOR, Operation.SET_PUBLIC));
		loadConfig.put("adminOnlyVectorSetDiscoverable",
				CatalogAdminSettings.adminOnly(Resource.VECTOR, Operation.SET_DISCOVERABLE));
		loadConfig.put("adminOnlyFunctionAdd", CatalogAdminSettings.adminOnly(Resource.FUNCTION, Operation.ADD));
		loadConfig.put("adminOnlyFunctionDelete", CatalogAdminSettings.adminOnly(Resource.FUNCTION, Operation.DELETE));
		loadConfig.put("adminOnlyFunctionAddAccess",
				CatalogAdminSettings.adminOnly(Resource.FUNCTION, Operation.ADD_ACCESS));
		loadConfig.put("adminOnlyFunctionSetPublic",
				CatalogAdminSettings.adminOnly(Resource.FUNCTION, Operation.SET_PUBLIC));
		loadConfig.put("adminOnlyFunctionSetDiscoverable",
				CatalogAdminSettings.adminOnly(Resource.FUNCTION, Operation.SET_DISCOVERABLE));
		loadConfig.put("adminOnlyGuardrailAdd", CatalogAdminSettings.adminOnly(Resource.GUARDRAIL, Operation.ADD));
		loadConfig.put("adminOnlyGuardrailDelete",
				CatalogAdminSettings.adminOnly(Resource.GUARDRAIL, Operation.DELETE));
		loadConfig.put("adminOnlyGuardrailAddAccess",
				CatalogAdminSettings.adminOnly(Resource.GUARDRAIL, Operation.ADD_ACCESS));
		loadConfig.put("adminOnlyGuardrailSetPublic",
				CatalogAdminSettings.adminOnly(Resource.GUARDRAIL, Operation.SET_PUBLIC));
		loadConfig.put("adminOnlyGuardrailSetDiscoverable",
				CatalogAdminSettings.adminOnly(Resource.GUARDRAIL, Operation.SET_DISCOVERABLE));
		// admin only for insight actions
		loadConfig.put("adminOnlyInsightAddAccess", AbstractSecurityUtils.adminOnlyInsightAddAccess());
		loadConfig.put("adminOnlyInsightSetPublic", AbstractSecurityUtils.adminOnlyInsightSetPublic());
		loadConfig.put("adminOnlyInsightShare", AbstractSecurityUtils.adminOnlyInsightShare());

		// return a boolean if we want to use a dedicated logout page
		// instead of redirecting to the login page
		loadConfig.put("useLogoutPage", DBLoader.useLogoutPage());

		// max file transfer size
		String fileTransferMax = Utility.getDIHelperProperty(Constants.FILE_TRANSFER_LIMIT);
		if (fileTransferMax != null) {
			try {
				loadConfig.put("file-limit", Integer.parseInt(fileTransferMax));
			} catch (Exception e) {
				classLogger.error("Failed to parse {}='{}' as an integer; skipping 'file-limit' config",
						Constants.FILE_TRANSFER_LIMIT, fileTransferMax, e);
			}
		}

		// shared file path
		String sharedFilePath = Utility.getDIHelperProperty(Constants.SHARED_FILE_PATH);
		if (sharedFilePath != null && !sharedFilePath.isEmpty()) {
			try {
				loadConfig.put("fileSharedPath", sharedFilePath);
			} catch (Exception e) {
				classLogger.error("Failed to set 'fileSharedPath' config from {}='{}'", Constants.SHARED_FILE_PATH,
						sharedFilePath, e);
			}
		}

		// version of the application
		try {
			Map<String, String> versionMap = VersionReactor.getVersionMap(false);
			loadConfig.put("version", versionMap);
		} catch (Exception e) {
			classLogger.error("Failed to load application version map; 'version' will be omitted from server config",
					e);
		}

		// send the default frame type
		String defaultFrameType = Utility.getDIHelperProperty(Constants.DEFAULT_FRAME_TYPE);
		if (defaultFrameType == null) {
			defaultFrameType = "GRID";
		}
		loadConfig.put("defaultFrameType", defaultFrameType);

		String defaultScriptingLanguage = Utility.getDIHelperProperty(Constants.DEFAULT_SCRIPTING_LANGUAGE);
		if (defaultScriptingLanguage == null) {
			defaultScriptingLanguage = "R";
		}
		loadConfig.put("defaultScriptingLanguage", defaultScriptingLanguage);

		// insights are cacheable by default
		boolean cacheableOnByDefault = Utility.getApplicationCacheInsight();
		loadConfig.put("cacheInsightByDefault", cacheableOnByDefault);
		int cacheMinutes = Utility.getApplicationCacheInsightMinutes();
		loadConfig.put("cacheInsightMinutes", cacheMinutes);
		boolean cacheEncrypt = Utility.getApplicationCacheEncrypt();
		loadConfig.put("cacheInsightEncrypt", cacheEncrypt);
		String cacheCron = Utility.getApplicationCacheCron();
		loadConfig.put("cacheCron", cacheCron);

		// to make welcome dialog optional
		boolean showWelcomeBanner = Utility.getWelcomeBannerOption();
		loadConfig.put("showWelcomeBanner", showWelcomeBanner);

		// send back the permission mapping
		loadConfig.put("permissionMappingString", AccessPermissionEnum.mapLevelNamesToIds());
		loadConfig.put("permissionMappingInteger", AccessPermissionEnum.mapLevelIdsToNames());

		// some initial pipeline / widget-menu filtering
		loadConfig.put("pipelineLandingFilter", Utility.getApplicationPipelineLandingFilter());
		loadConfig.put("pipelineSourceFilter", Utility.getApplicationPipelineSourceFilter());
		loadConfig.put("widgetTabShareExportList", Utility.getApplicationWidgetTabShareExportList());
		// loadConfig.put("widgetTabExportDashboard",
		// Utility.getApplicationWidgetTabExportDashboard());
		loadConfig.put("adminOnlyViewMenuBarFlag", Utility.getAdminOnlyViewMenuBarFlag());
		loadConfig.put("adminOnlyNonAprrovedFlag", Utility.getAdminOnlyNonApprovedFlag());

		loadConfig.put("applicationUrl", Utility.getApplicationUrl());
		// The map is published only once it is full, so another thread that reads
		// the volatile field never sees a half built map
		ServerConfigurationResource.config = loadConfig;
	}

	private static Map<String, Object> getConfiguration(@Context HttpServletRequest request, User user) {
		HttpSession session = request.getSession();

		// A copy of the shared values, so what this request adds never reaches the
		// map other requests read
		Map<String, Object> myConfiguration = new HashMap<>();
		myConfiguration.putAll(config);
		// session timeout
		// in case we have different timeout for the admin
		// we have this grab for this session what the timeout value is
		myConfiguration.put("timeout", (double) session.getMaxInactiveInterval() / 60);
		// append values that can change without restarting the server
		// logins allowed
		myConfiguration.put("loginsAllowed", SocialPropertiesUtil.getInstance().getLoginsAllowed());
		// get a list of all the logins and the display name and if it is oauth
		myConfiguration.put("availableProviders", SocialPropertiesUtil.getInstance().getAvailableProviders());
		// is native registration allowed
		myConfiguration.put("nativeRegistration", SocialPropertiesUtil.getInstance().isNativeRegistrationAllowed());
		// can user searches look in the Microsoft directory
		myConfiguration.put("msGraphLookup", MicrosoftGraphUserLookup.isEnabled());

		// password requirements
		try {
			myConfiguration.put("passwordRequirements",
					PasswordRequirements.getInstance().getAllPasswordRequirements());
		} catch (Exception e) {
			classLogger.error(
					"Failed to load password requirements; 'passwordRequirements' will be omitted from server config",
					e);
		}
		// current logins
		// TODO: added 2022-02-25
		// TODO: should move away from logins cause sometimes people are using this as
		// if the name is the ID
		// TODO: but not sure where this is all happening, so sending both keys for now
		myConfiguration.put("logins", User.getLoginNames(user));
		myConfiguration.put("loginDetails", User.getLoginDetails(user));
		// the login the session belongs to. signing out of any other provider keeps
		// the session, while signing out of this one would end or change it
		AuthProvider primaryLogin = user == null ? null : user.getPrimaryLogin();
		if (primaryLogin != null) {
			myConfiguration.put("primaryLogin", primaryLogin.toString().toUpperCase());
		}
		// which connector apps each OAuth sign in lets the connectors use, judged here
		// from the scopes it asks for, so a client can tell which apps can work before
		// it calls them. only whether each app can work is sent, never the scopes, and
		// only to a user signed in to the platform
		if (user != null && user.isLoggedIn()) {
			myConfiguration.put("connectorAccess", ConnectorScopeAccess.getConnectorAccess());
		}
		// themes
		myConfiguration.put("theme", AdminThemeUtils.getActiveAdminTheme());
		// add if we are using csrf
		// The CSRF filter sets this attribute on the session of each request it
		// checks; a session without it reads as false
		myConfiguration.put("csrf", Boolean.parseBoolean(session.getAttribute("csrf") + ""));
		// add metakey options
		myConfiguration.put("databaseMetaKeys", SecurityEngineUtils.getMetakeyOptions(null));
		myConfiguration.put("engineMetaKeys", SecurityEngineUtils.getMetakeyOptions(null));
		myConfiguration.put("projectMetaKeys", SecurityProjectUtils.getMetakeyOptions(null));
		myConfiguration.put("insightMetaKeys", SecurityInsightUtils.getMetakeyOptions(null));
		myConfiguration.put("userMetaKeys", SecurityUserUtils.getMetakeyOptions(null));
		myConfiguration.put("notificationEnabled", Utility.isNotificationDatabaseEnabled());
		myConfiguration.put("auditLogEnabled", Utility.isAuditLogsDatabaseEnabled());
		// current date
		myConfiguration.put("systemDate", new SemossDate(Utility.getCurrentZonedDateTimeUTC()));

		return myConfiguration;
	}

	@GET
	@Path("/")
	@Produces("application/json")
	@io.swagger.v3.oas.annotations.Operation(operationId = "config", summary = "Read the server configuration", description = "Returns platform settings, login providers and, when signed in, the session's logins.")
	@ApiResponse(responseCode = "200", description = "The server configuration", content = @Content(mediaType = "application/json", schema = @Schema(implementation = ServerConfig.class)))
	public Response getServerConfig(@Context HttpServletRequest request, @Context HttpServletResponse response,
			@Context FilterChain filterChain) {
		List<NewCookie> newCookies = new ArrayList<>();
		Map<String, Object> config = getConfig(request);

		try {
			ResourceUtility.getUser(request);
		} catch (IllegalAccessException e) {
			// this errors when no user exists in the session
			// should happen every time this is called
			// since FE only calls this method on browser startup
			// clean up any invalid cookies on the browser
			WebUtility.dropSessionWithoutUser(request, newCookies);
		}

		// Cache-Control private keeps shared caches such as proxies from storing
		// an answer that holds this session's logins
		return WebUtility.getResponseNoCache(config, 200, newCookies.toArray(new NewCookie[] {}));
	}

	@GET
	@Path("/fetchCsrf")
	@Produces("application/json")
	public Response fetchCsrf(@Context HttpServletRequest request, @Context HttpServletResponse response) {
		// create the session
		request.getSession(true);
		return WebUtility.getResponse(true, 200);
	}

	/**
	 * Return every JAX-RS endpoint registered with this application as a flat JSON
	 * list, sorted by path. Discovery is reflection-driven: we walk the resource
	 * classes, read each class's {@code @Path}, and for every method carrying an
	 * HTTP-method annotation (anything meta-annotated with {@link HttpMethod}) we
	 * emit verb, path, owning resource class, Java method name, and the
	 * {@code @Consumes}/{@code @Produces} content types.
	 * <p>
	 * Resources whose simple class name starts with {@code "Admin"} are only
	 * included when the calling user is logged in and an admin. Other callers get
	 * the rest of the catalog without those entries.
	 *
	 * @param request     the incoming HTTP request (used only to prefix the
	 *                    application context path on each path so callers see real
	 *                    URLs, not relative paths)
	 * @param application the JAX-RS application, injected by the container
	 * @return 200 with {@code {"contextPath": "...", "endpoints": [...]}}
	 */
	@GET
	@Path("/endpoints")
	@Produces("application/json")
	public Response listEndpoints(@Context HttpServletRequest request, @Context Application application) {
		// admin gating: callers who are not a logged-in admin do not see
		// endpoints from resources whose simple class name starts with
		// "Admin" (e.g. AdminUserAuthorizationResource).
		boolean includeAdminResources = false;
		try {
			User user = ResourceUtility.getUser(request);
			includeAdminResources = Boolean.TRUE.equals(SecurityAdminUtils.userIsAdmin(user));
		} catch (IllegalAccessException e) {
			// no user in session - leave includeAdminResources = false
		}

		List<Map<String, Object>> endpoints = new ArrayList<>();

		for (Class<?> cls : application.getClasses()) {
			if (!includeAdminResources && cls.getSimpleName().startsWith("Admin")) {
				continue;
			}
			Path classPath = cls.getAnnotation(Path.class);
			String basePath = classPath == null ? "" : classPath.value();
			String[] classConsumes = consumesValues(cls.getAnnotation(Consumes.class));
			String[] classProduces = producesValues(cls.getAnnotation(Produces.class));

			for (Method method : cls.getMethods()) {
				String httpMethod = resolveHttpMethod(method);
				if (httpMethod == null) {
					continue;
				}
				Path methodPath = method.getAnnotation(Path.class);
				String fullPath = joinPath(basePath, methodPath == null ? "" : methodPath.value());

				String[] consumes = orFallback(consumesValues(method.getAnnotation(Consumes.class)), classConsumes);
				String[] produces = orFallback(producesValues(method.getAnnotation(Produces.class)), classProduces);

				Map<String, Object> entry = new HashMap<>();
				entry.put("method", httpMethod);
				entry.put("path", fullPath);
				entry.put("resource", cls.getSimpleName());
				entry.put("operation", method.getName());
				if (consumes.length > 0) {
					entry.put("consumes", Arrays.asList(consumes));
				}
				if (produces.length > 0) {
					entry.put("produces", Arrays.asList(produces));
				}
				endpoints.add(entry);
			}
		}

		endpoints.sort(Comparator.comparing((Map<String, Object> e) -> (String) e.get("path"))
				.thenComparing(e -> (String) e.get("method")));

		Map<String, Object> result = new HashMap<>();
		result.put("contextPath", request.getContextPath());
		result.put("count", endpoints.size());
		result.put("includesAdminResources", includeAdminResources);
		result.put("endpoints", endpoints);
		return WebUtility.getResponse(result, 200);
	}

	/**
	 * Walk the method's annotations looking for one whose annotation type is itself
	 * meta-annotated with {@link HttpMethod} - that's the contract every standard
	 * verb annotation ({@code @GET}, {@code @POST}, ...) follows.
	 *
	 * @param method the candidate resource method
	 * @return the HTTP verb string (e.g. {@code "GET"}), or {@code null} when the
	 *         method is not a JAX-RS endpoint
	 */
	private static String resolveHttpMethod(Method method) {
		for (Annotation ann : method.getAnnotations()) {
			HttpMethod hm = ann.annotationType().getAnnotation(HttpMethod.class);
			if (hm != null) {
				return hm.value();
			}
		}
		return null;
	}

	/**
	 * Concatenate a class-level and method-level {@code @Path} value, ensuring
	 * exactly one slash between them and no trailing slash on the result.
	 */
	private static String joinPath(String base, String suffix) {
		String b = base == null ? "" : base.trim();
		String s = suffix == null ? "" : suffix.trim();
		if (!b.startsWith("/")) {
			b = "/" + b;
		}
		while (b.endsWith("/")) {
			b = b.substring(0, b.length() - 1);
		}
		if (s.isEmpty()) {
			return b.isEmpty() ? "/" : b;
		}
		if (!s.startsWith("/")) {
			s = "/" + s;
		}
		while (s.length() > 1 && s.endsWith("/")) {
			s = s.substring(0, s.length() - 1);
		}
		return b + s;
	}

	private static String[] consumesValues(Consumes ann) {
		return ann == null ? new String[0] : ann.value();
	}

	private static String[] producesValues(Produces ann) {
		return ann == null ? new String[0] : ann.value();
	}

	private static String[] orFallback(String[] primary, String[] fallback) {
		return primary != null && primary.length > 0 ? primary : fallback;
	}

}
