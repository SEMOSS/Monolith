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
package prerna.semoss.web.services.local.auth;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.javatuples.Pair;

import com.google.gson.Gson;

import jakarta.annotation.security.PermitAll;
import jakarta.servlet.ServletContext;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MultivaluedMap;
import jakarta.ws.rs.core.Response;
import prerna.auth.AccessPermissionEnum;
import prerna.auth.AccessToken;
import prerna.auth.User;
import prerna.auth.utils.SecurityAdminUtils;
import prerna.auth.utils.SecurityEngineUtils;
import prerna.auth.utils.SecurityModelUsageLimitUtils;
import prerna.auth.utils.reactors.admin.AdminMyEnginesReactor;
import prerna.engine.impl.SmssEditCopy;
import prerna.graph.utility.MsGraphUtility;
import prerna.io.connector.ms.MicrosoftGraphUserLookup;
import prerna.om.Insight;
import prerna.sablecc2.om.GenRowStruct;
import prerna.sablecc2.om.PixelDataType;
import prerna.sablecc2.om.ReactorKeysEnum;
import prerna.sablecc2.om.nounmeta.NounMetadata;
import prerna.semoss.web.services.local.EngineRouteResource;
import prerna.semoss.web.services.local.ResourceUtility;
import prerna.util.Constants;
import prerna.web.services.util.WebUtility;

@Path("/auth/admin/engine")
@PermitAll
public class AdminEngineAuthorizationResource extends AbstractAdminResource {

	private static final Logger classLogger = LogManager.getLogger(AdminEngineAuthorizationResource.class);
	/**
	 * The form field for a model usage limit, as JSON, empty for no limit defined.
	 * An edit without it keeps the person's limit.
	 */
	private static final String USAGE_LIMIT = "usageLimit";

	@Context
	protected ServletContext context;

	/**
	 * Lists every engine on the server for an admin, sorted by name.
	 *
	 * @param request              the request, whose session holds the signed in
	 *                             user
	 * @param engineFilter         keep only these engine ids; null or empty for
	 *                             every engine
	 * @param engineTypes          keep only the engines of these types; null or
	 *                             empty for every type
	 * @param searchTerm           keep only the engines whose id, name, or display
	 *                             name matches; null or blank for no search
	 * @param limit                the most engines to return, or null for no limit
	 * @param offset               how many engines to skip, or null for none
	 * @param metaKeys             the metadata keys to add to each engine; null or
	 *                             empty for all of them, and markdown is never
	 *                             added
	 * @param noMeta               true to leave the metadata out
	 * @param includeUserTracking  true to add how many upvotes each engine has and
	 *                             whether the user gave one
	 * @param permissionUser       the user id whose level on each engine is added
	 *                             and checked by {@code effectivePermissions}; null
	 *                             or blank for none
	 * @param permissionUserType   the login type of {@code permissionUser}, such as
	 *                             {@code NATIVE}; required with it
	 * @param effectivePermissions keep only the engines on which permissionUser has
	 *                             one of these level ids now; null or empty for no
	 *                             filter
	 * @param createdBy            keep only the engines made by one of these
	 *                             people, as a JSON list of objects with an
	 *                             {@code id} and a login {@code type}; null or
	 *                             blank for no filter
	 * @param createdByMe          true to keep the engines the admin made, along
	 *                             with those of {@code createdBy}
	 * @return the response: one map per engine, with its details and metadata; or
	 *         400 with the reason when a filter cannot be used
	 */
	@GET
	@Produces("application/json")
	@Path("getEngines")
	public Response getEnginesGET(@Context HttpServletRequest request,
			@QueryParam("engineId") List<String> engineFilter, @QueryParam("engineTypes") List<String> engineTypes,
			@QueryParam("filterWord") String searchTerm, @QueryParam("limit") Integer limit,
			@QueryParam("offset") Integer offset, @QueryParam("metaKeys") List<String> metaKeys,
//			@QueryParam("metaFilters") Map<String, Object> metaFilters,
			@QueryParam("noMeta") Boolean noMeta, @QueryParam("userT") Boolean includeUserTracking,
			@QueryParam("permissionUser") String permissionUser,
			@QueryParam("permissionUserType") String permissionUserType,
			@QueryParam("effectivePermissions") List<Integer> effectivePermissions,
			@QueryParam("createdBy") String createdBy, @QueryParam("createdByMe") Boolean createdByMe) {
		engineFilter = WebUtility.inputSanitizer(engineFilter);
		engineTypes = WebUtility.inputSanitizer(engineTypes);
		metaKeys = WebUtility.inputSanitizer(metaKeys);
		searchTerm = WebUtility.inputSQLSanitizer(searchTerm);

		User user = null;
		try {
			user = ResourceUtility.getUser(request);
			performAdminCheck(request, user);
		} catch (IllegalAccessException e) {
			classLogger.warn("User is trying to get all engines when not an admin");
			classLogger.error("Failed to retrieve engines.", e);
			Map<String, String> errorMap = new HashMap<String, String>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 401);
		}

		AdminMyEnginesReactor reactor = new AdminMyEnginesReactor();
		reactor.In();
		Insight temp = new Insight();
		temp.setUser(user);
		reactor.setInsight(temp);
		searchTerm = WebUtility.inputSQLSanitizer(searchTerm);
		if (searchTerm != null) {
			GenRowStruct struct = new GenRowStruct();
			struct.add(new NounMetadata(searchTerm, PixelDataType.CONST_STRING));
			reactor.getNounStore().addNoun(ReactorKeysEnum.FILTER_WORD.getKey(), struct);
		}
		if (limit != null) {
			GenRowStruct struct = new GenRowStruct();
			struct.add(new NounMetadata(limit, PixelDataType.CONST_INT));
			reactor.getNounStore().addNoun(ReactorKeysEnum.LIMIT.getKey(), struct);
		}
		if (offset != null) {
			GenRowStruct struct = new GenRowStruct();
			struct.add(new NounMetadata(offset, PixelDataType.CONST_INT));
			reactor.getNounStore().addNoun(ReactorKeysEnum.OFFSET.getKey(), struct);
		}
		if (engineFilter != null && !engineFilter.isEmpty()) {
			GenRowStruct struct = new GenRowStruct();
			for (String engine : engineFilter) {
				struct.add(new NounMetadata(WebUtility.inputSanitizer(engine), PixelDataType.CONST_STRING));
			}
			reactor.getNounStore().addNoun(ReactorKeysEnum.ENGINE.getKey(), struct);
		}
		if (engineTypes != null && !engineTypes.isEmpty()) {
			GenRowStruct struct = new GenRowStruct();
			for (String eType : engineTypes) {
				struct.add(new NounMetadata(WebUtility.inputSanitizer(eType), PixelDataType.CONST_STRING));
			}
			reactor.getNounStore().addNoun(ReactorKeysEnum.ENGINE_TYPE.getKey(), struct);
		}
		if (metaKeys != null && !metaKeys.isEmpty()) {
			GenRowStruct struct = new GenRowStruct();
			for (String metaK : metaKeys) {
				struct.add(new NounMetadata(WebUtility.inputSanitizer(metaK), PixelDataType.CONST_STRING));
			}
			reactor.getNounStore().addNoun(ReactorKeysEnum.META_KEYS.getKey(), struct);
		}
//		if(metaFilters != null) {
//			GenRowStruct struct = new GenRowStruct();
//			struct.add(new NounMetadata(metaFilters, PixelDataType.MAP));
//			reactor.getNounStore().addNoun(ReactorKeysEnum.META_FILTERS.getKey(), struct);
//		}
		if (noMeta != null) {
			GenRowStruct struct = new GenRowStruct();
			struct.add(new NounMetadata(noMeta, PixelDataType.BOOLEAN));
			reactor.getNounStore().addNoun(ReactorKeysEnum.NO_META.getKey(), struct);
		}
		if (includeUserTracking != null) {
			GenRowStruct struct = new GenRowStruct();
			struct.add(new NounMetadata(includeUserTracking, PixelDataType.BOOLEAN));
			reactor.getNounStore().addNoun(ReactorKeysEnum.INCLUDE_USERTRACKING_KEY.getKey(), struct);
		}

		if (permissionUser != null && !permissionUser.trim().isEmpty()) {
			GenRowStruct struct = new GenRowStruct();
			struct.add(new NounMetadata(permissionUser.trim(), PixelDataType.CONST_STRING));
			reactor.getNounStore().addNoun("permissionUser", struct);
		}
		if (permissionUserType != null && !permissionUserType.trim().isEmpty()) {
			GenRowStruct struct = new GenRowStruct();
			struct.add(new NounMetadata(permissionUserType.trim(), PixelDataType.CONST_STRING));
			reactor.getNounStore().addNoun("permissionUserType", struct);
		}
		if (effectivePermissions != null && !effectivePermissions.isEmpty()) {
			GenRowStruct struct = new GenRowStruct();
			for (Integer permission : effectivePermissions) {
				struct.add(new NounMetadata(permission, PixelDataType.CONST_INT));
			}
			reactor.getNounStore().addNoun("effectivePermissions", struct);
		}
		if (createdBy != null && !createdBy.trim().isEmpty()) {
			GenRowStruct struct = new GenRowStruct();
			for (Object creator : new Gson().fromJson(createdBy, List.class)) {
				struct.add(new NounMetadata(creator, PixelDataType.MAP));
			}
			reactor.getNounStore().addNoun("createdBy", struct);
		}
		if (createdByMe != null) {
			GenRowStruct struct = new GenRowStruct();
			struct.add(new NounMetadata(createdByMe, PixelDataType.BOOLEAN));
			reactor.getNounStore().addNoun("createdByMe", struct);
		}

		return listEngines(reactor);
	}

	/**
	 * Lists every engine on the server for an admin, sorted by name, with the
	 * filters sent as a form. It takes a filter on metadata, {@code metaFilters},
	 * as a JSON object of metadata keys and values.
	 *
	 * @param request the request, whose session holds the signed in user and whose
	 *                form holds the filters: filterWord, limit, offset, engineId,
	 *                engineTypes, metaKeys, metaFilters, noMeta, userT,
	 *                permissionUser and the permissionUserType required with it,
	 *                effectivePermissions, createdBy and createdByMe
	 * @return the response: one map per engine, with its details and metadata; or
	 *         400 with the reason when a filter cannot be used
	 */
	@POST
	@Produces("application/json")
	@Path("getEngines")
	public Response getEnginesPOST(@Context HttpServletRequest request) {
		User user = null;
		try {
			user = ResourceUtility.getUser(request);
			performAdminCheck(request, user);
		} catch (IllegalAccessException e) {
			classLogger.warn("User is trying to get all engines when not an admin");
			classLogger.error("Failed to retrieve engines.", e);
			Map<String, String> errorMap = new HashMap<String, String>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 401);
		}

		AdminMyEnginesReactor reactor = new AdminMyEnginesReactor();
		reactor.In();
		Insight temp = new Insight();
		temp.setUser(user);
		reactor.setInsight(temp);

		Map<String, String[]> parameterMap = request.getParameterMap();

		if (parameterMap.containsKey("filterWord") && parameterMap.get("filterWord") != null
				&& parameterMap.get("filterWord").length > 0) {
			GenRowStruct struct = new GenRowStruct();
			struct.add(new NounMetadata(parameterMap.get("filterWord")[0], PixelDataType.CONST_STRING));
			reactor.getNounStore().addNoun(ReactorKeysEnum.FILTER_WORD.getKey(), struct);
		}
		if (parameterMap.containsKey("limit") && parameterMap.get("limit") != null
				&& parameterMap.get("limit").length > 0) {
			GenRowStruct struct = new GenRowStruct();
			struct.add(new NounMetadata(parameterMap.get("limit")[0], PixelDataType.CONST_INT));
			reactor.getNounStore().addNoun(ReactorKeysEnum.LIMIT.getKey(), struct);
		}
		if (parameterMap.containsKey("offset") && parameterMap.get("offset") != null
				&& parameterMap.get("offset").length > 0) {
			GenRowStruct struct = new GenRowStruct();
			struct.add(new NounMetadata(parameterMap.get("offset")[0], PixelDataType.CONST_INT));
			reactor.getNounStore().addNoun(ReactorKeysEnum.OFFSET.getKey(), struct);
		}
		if (parameterMap.containsKey("engineId") && parameterMap.get("engineId") != null
				&& parameterMap.get("engineId").length > 0) {
			GenRowStruct struct = new GenRowStruct();
			String[] engineFilter = parameterMap.get("engineId");
			for (String engine : engineFilter) {
				struct.add(new NounMetadata(engine, PixelDataType.CONST_STRING));
			}
			reactor.getNounStore().addNoun(ReactorKeysEnum.ENGINE.getKey(), struct);
		}
		if (parameterMap.containsKey("engineTypes") && parameterMap.get("engineTypes") != null
				&& parameterMap.get("engineTypes").length > 0) {
			GenRowStruct struct = new GenRowStruct();
			String[] engineTypes = parameterMap.get("engineTypes");
			for (String eType : engineTypes) {
				struct.add(new NounMetadata(eType, PixelDataType.CONST_STRING));
			}
			reactor.getNounStore().addNoun(ReactorKeysEnum.ENGINE_TYPE.getKey(), struct);
		}
		if (parameterMap.containsKey("metaKeys") && parameterMap.get("metaKeys") != null
				&& parameterMap.get("metaKeys").length > 0) {
			GenRowStruct struct = new GenRowStruct();
			String[] metaKeys = parameterMap.get("metaKeys");
			for (String metaK : metaKeys) {
				struct.add(new NounMetadata(metaK, PixelDataType.CONST_STRING));
			}
			reactor.getNounStore().addNoun(ReactorKeysEnum.META_KEYS.getKey(), struct);
		}
		if (parameterMap.containsKey("metaFilters") && parameterMap.get("metaFilters") != null
				&& parameterMap.get("metaFilters").length > 0) {
			Map<String, Object> metaFilters = new Gson().fromJson(parameterMap.get("metaFilters")[0], Map.class);
			GenRowStruct struct = new GenRowStruct();
			struct.add(new NounMetadata(metaFilters, PixelDataType.MAP));
			reactor.getNounStore().addNoun(ReactorKeysEnum.META_FILTERS.getKey(), struct);
		}
		if (parameterMap.containsKey("noMeta") && parameterMap.get("noMeta") != null
				&& parameterMap.get("noMeta").length > 0) {
			GenRowStruct struct = new GenRowStruct();
			struct.add(new NounMetadata(parameterMap.get("noMeta")[0], PixelDataType.BOOLEAN));
			reactor.getNounStore().addNoun(ReactorKeysEnum.NO_META.getKey(), struct);
		}
		if (parameterMap.containsKey("userT") && parameterMap.get("userT") != null
				&& parameterMap.get("userT").length > 0) {
			GenRowStruct struct = new GenRowStruct();
			struct.add(new NounMetadata(parameterMap.get("userT")[0], PixelDataType.BOOLEAN));
			reactor.getNounStore().addNoun(ReactorKeysEnum.INCLUDE_USERTRACKING_KEY.getKey(), struct);
		}

		if (parameterMap.containsKey("permissionUser") && parameterMap.get("permissionUser") != null
				&& parameterMap.get("permissionUser").length > 0) {
			GenRowStruct struct = new GenRowStruct();
			struct.add(new NounMetadata(parameterMap.get("permissionUser")[0].trim(), PixelDataType.CONST_STRING));
			reactor.getNounStore().addNoun("permissionUser", struct);
		}
		if (parameterMap.containsKey("permissionUserType") && parameterMap.get("permissionUserType") != null
				&& parameterMap.get("permissionUserType").length > 0) {
			GenRowStruct struct = new GenRowStruct();
			struct.add(new NounMetadata(parameterMap.get("permissionUserType")[0].trim(), PixelDataType.CONST_STRING));
			reactor.getNounStore().addNoun("permissionUserType", struct);
		}
		if (parameterMap.containsKey("effectivePermissions") && parameterMap.get("effectivePermissions") != null
				&& parameterMap.get("effectivePermissions").length > 0) {
			GenRowStruct struct = new GenRowStruct();
			for (String permission : parameterMap.get("effectivePermissions")) {
				struct.add(new NounMetadata(Integer.valueOf(permission.trim()), PixelDataType.CONST_INT));
			}
			reactor.getNounStore().addNoun("effectivePermissions", struct);
		}
		if (parameterMap.containsKey("createdBy") && parameterMap.get("createdBy") != null
				&& parameterMap.get("createdBy").length > 0) {
			GenRowStruct struct = new GenRowStruct();
			for (Object creator : new Gson().fromJson(parameterMap.get("createdBy")[0], List.class)) {
				struct.add(new NounMetadata(creator, PixelDataType.MAP));
			}
			reactor.getNounStore().addNoun("createdBy", struct);
		}
		if (parameterMap.containsKey("createdByMe") && parameterMap.get("createdByMe") != null
				&& parameterMap.get("createdByMe").length > 0) {
			GenRowStruct struct = new GenRowStruct();
			struct.add(new NounMetadata(Boolean.parseBoolean(parameterMap.get("createdByMe")[0].trim()),
					PixelDataType.BOOLEAN));
			reactor.getNounStore().addNoun("createdByMe", struct);
		}

		return listEngines(reactor);
	}

	/**
	 * Runs the reactor that lists the engines and answers with what it lists.
	 *
	 * @param reactor the reactor, with the admin and the filters set on it
	 * @return the response: one map per engine; or 400 with the reason when a
	 *         filter cannot be used, such as a {@code permissionUser} with no
	 *         {@code permissionUserType}
	 */
	private static Response listEngines(AdminMyEnginesReactor reactor) {
		try {
			return WebUtility.getResponse(reactor.execute().getValue(), 200);
		} catch (IllegalArgumentException e) {
			classLogger.warn("Unable to list all engines: {}", e.getMessage());
			return ResourceUtility.errorResponse(e.getMessage(), 400);
		}
	}

	/**
	 * Lists the engines a person has a grant on, with the level of each, for an
	 * admin.
	 *
	 * The person is {@code userId}, with their login type as {@code userType}; with
	 * no type, the grants of every login of the id are read.
	 *
	 * @param request     the request, whose session holds the signed in user
	 * @param userId      the person's user id
	 * @param userType    the person's login type, such as {@code NATIVE}; null or
	 *                    blank for every login of the id
	 * @param engineTypes keep only the engines of these types; null or empty for
	 *                    every type
	 * @param searchTerm  keep only the engines whose id, name, or display name
	 *                    matches; null or blank for no search
	 * @param limit       the most engines to return, or 0 or less for all
	 * @param offset      the engines to skip, or 0 or less for none
	 * @return the response: a row for each grant, with the engine and the level
	 */
	@GET
	@Path("/getAllUserEngines")
	@Produces("application/json")
	public Response getAllUserEngines(@Context HttpServletRequest request, @QueryParam("userId") String userId,
			@QueryParam("userType") String userType, @QueryParam("engineTypes") List<String> engineTypes,
			@QueryParam("searchTerm") String searchTerm, @QueryParam("limit") long limit,
			@QueryParam("offset") long offset) {
		userId = WebUtility.inputSQLSanitizer(userId);
		String loginType = ResourceUtility.readLoginType(userType);
		searchTerm = WebUtility.inputSQLSanitizer(searchTerm);
		engineTypes = WebUtility.inputSanitizer(engineTypes);
		SecurityAdminUtils adminUtils = null;
		User user = null;
		try {
			user = ResourceUtility.getUser(request);
			adminUtils = performAdminCheck(request, user);
		} catch (IllegalAccessException e) {
			classLogger.warn("User is trying to pull the engines that user {} has access to when not an admin", userId);
			classLogger.error("Failed to retrieve all user engines.", e);
			Map<String, String> errorMap = new HashMap<String, String>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 401);
		}

		return WebUtility.getResponse(
				adminUtils.getAllUserEngines(userId, loginType, engineTypes, searchTerm, limit, offset), 200);
	}

	/**
	 * Lists the engines a person has no grant on, for an admin to give them access.
	 *
	 * The person is {@code userId}, with their login type as {@code userType}; with
	 * no type, the grants of every login of the id are read.
	 *
	 * @param request     the request, whose session holds the signed in user
	 * @param userId      the person's user id
	 * @param userType    the person's login type, such as {@code NATIVE}; null or
	 *                    blank for every login of the id
	 * @param engineTypes keep only the engines of these types; null or empty for
	 *                    every type
	 * @param searchTerm  keep only the engines whose id, name, or display name
	 *                    matches; null or blank for no search
	 * @param limit       the most engines to return, or 0 or less for all
	 * @param offset      the engines to skip, or 0 or less for none
	 * @return the response: a row for each engine the person has no access to, with
	 *         its id, names and type
	 */
	@GET
	@Path("/getUserEnginesNoCredentials")
	@Produces("application/json")
	public Response getUserEnginesNoCredentials(@Context HttpServletRequest request,
			@QueryParam("userId") String userId, @QueryParam("userType") String userType,
			@QueryParam("engineTypes") List<String> engineTypes, @QueryParam("searchTerm") String searchTerm,
			@QueryParam("limit") long limit, @QueryParam("offset") long offset) {
		userId = WebUtility.inputSQLSanitizer(userId);
		String loginType = ResourceUtility.readLoginType(userType);
		searchTerm = WebUtility.inputSQLSanitizer(searchTerm);
		engineTypes = WebUtility.inputSanitizer(engineTypes);
		SecurityAdminUtils adminUtils = null;
		User user = null;
		try {
			user = ResourceUtility.getUser(request);
			adminUtils = performAdminCheck(request, user);
		} catch (IllegalAccessException e) {
			classLogger.warn("Non-admin user tried to list the engines that user {} does not have access to", userId);
			classLogger.error("Failed to list the engines that user {} does not have access to", userId, e);
			Map<String, String> errorMap = new HashMap<String, String>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 401);
		}

		return WebUtility.getResponse(
				adminUtils.getUserEnginesNoCredentials(userId, loginType, engineTypes, searchTerm, limit, offset), 200);
	}

	/**
	 * Gives a person one level on every engine of the given types, for an admin.
	 *
	 * @param request the request, whose session holds the admin
	 * @param form    {@code userId} (the person), {@code userType} (their login
	 *                type; with none, the id's sole login is used),
	 *                {@code permission} (OWNER, EDIT or READ_ONLY), {@code endDate}
	 *                (optional, an ISO date and time with a zone; missing or blank,
	 *                the engines the person has access to keep their end date and
	 *                the others are given with no end date), {@code isAddNew} (true
	 *                adds the engines the person has no access to, and anything
	 *                else changes the ones they have access to) and
	 *                {@code engineTypes} (optional, a JSON list; with none, every
	 *                type)
	 * @return 200 when the access is given, 400 with the reason when it cannot be,
	 *         and 401 for a user who is not an admin
	 */
	@POST
	@Path("/grantAllEngines")
	@Produces("application/json")
	public Response grantAllEngines(@Context HttpServletRequest request, MultivaluedMap<String, String> form) {
		SecurityAdminUtils adminUtils = null;
		User user = null;
		String userId = WebUtility.inputSQLSanitizer(form.getFirst("userId"));
		String userType = ResourceUtility.readLoginType(form.getFirst("userType"));
		String permission = WebUtility.inputSanitizer(form.getFirst("permission"));
		boolean isAddNew = Boolean.parseBoolean(form.getFirst("isAddNew") + "");
		String endDate = ResourceUtility.readEndDate(form.getFirst("endDate"));
		List<String> engineTypes = null;
		if (form.getFirst("engineTypes") != null) {
			engineTypes = new Gson().fromJson(form.getFirst("engineTypes"), List.class);
			engineTypes = WebUtility.inputSanitizer(engineTypes);
		}

		String logETypes = (engineTypes == null || engineTypes.isEmpty()) ? "[ALL]"
				: ("[" + String.join(", ", engineTypes) + "]");

		try {
			user = ResourceUtility.getUser(request);
			adminUtils = performAdminCheck(request, user);
		} catch (IllegalAccessException e) {
			classLogger.warn("User is trying to grant all the engines of type {} to user {} when not an admin",
					logETypes, userId);
			classLogger.error("Failed to grant all engines.", e);
			Map<String, String> errorMap = new HashMap<String, String>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 401);
		}

		try {
			adminUtils.grantAllEngines(userId, userType, AccessPermissionEnum.requireValidLevelName(permission),
					isAddNew, engineTypes, user, endDate);
		} catch (Exception e) {
			classLogger.error("Failed to grant all engines.", e);
			Map<String, String> errorMap = new HashMap<String, String>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 400);
		}

		// log the operation
		classLogger.info("User has granted all engines of type {} to {} with permission {}", logETypes, userId,
				permission);

		Map<String, Object> ret = new HashMap<String, Object>();
		ret.put("success", true);
		return WebUtility.getResponse(ret, 200);
	}

	/**
	 * Gives everyone who has no access to an engine one level on it, for an admin.
	 *
	 * @param request the request, whose session holds the admin
	 * @param form    {@code engineId}, {@code permission} (OWNER, EDIT or
	 *                READ_ONLY) and {@code endDate} (optional, an ISO date and time
	 *                with a zone; missing or blank, the access never ends)
	 * @return 200 when the access is given, 400 with the reason when it cannot be,
	 *         and 401 for a user who is not an admin
	 */
	@POST
	@Path("/grantNewUsersEngineAccess")
	@Produces("application/json")
	public Response grantNewUsersEngineAccess(@Context HttpServletRequest request,
			MultivaluedMap<String, String> form) {
		SecurityAdminUtils adminUtils = null;
		User user = null;
		String permission = WebUtility.inputSanitizer(form.getFirst("permission"));
		String engineId = WebUtility.inputSanitizer(form.getFirst("engineId"));
		String endDate = ResourceUtility.readEndDate(form.getFirst("endDate"));
		try {
			user = ResourceUtility.getUser(request);
			adminUtils = performAdminCheck(request, user);
		} catch (IllegalAccessException e) {
			classLogger.warn("User is trying to grant engine to new users when not an admin");
			classLogger.error("Failed to grant new users engine access.", e);
			Map<String, String> errorMap = new HashMap<String, String>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 401);
		}

		try {
			adminUtils.grantNewUsersEngineAccess(engineId, AccessPermissionEnum.requireValidLevelName(permission), user,
					endDate);
		} catch (Exception e) {
			classLogger.error("Failed to grant new users engine access.", e);
			Map<String, String> errorMap = new HashMap<String, String>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 400);
		}

		// log the operation
		classLogger.info("User has granted engine {} to new users with permission {}", engineId, permission);

		Map<String, Object> ret = new HashMap<String, Object>();
		ret.put("success", true);
		return WebUtility.getResponse(ret, 200);
	}

	/**
	 * Get the engine users and their permissions. On a model, each row has its
	 * {@code usage_limit}.
	 *
	 * @param request    the request, whose session holds the signed in user
	 * @param engineId   the engine
	 * @param userId     used as the search text when there is no {@code searchTerm}
	 * @param searchTerm text to find in the id, name, username or email; null or
	 *                   blank for no search
	 * @param permission the level to keep, by name; null or blank for every level,
	 *                   and a name that is not a level is read as Read-Only
	 * @param limit      the most people to return, or 0 or less for all
	 * @param offset     the people to skip, or 0 or less for none
	 * @return the response: a page of the people as {@code members}, and how many
	 *         match in all as {@code totalMembers}
	 */
	@GET
	@Produces("application/json")
	@Path("getEngineUsers")
	public Response getEngineUsers(@Context HttpServletRequest request, @QueryParam("engineId") String engineId,
			@QueryParam("userId") String userId, @QueryParam("searchTerm") String searchTerm,
			@QueryParam("permission") String permission, @QueryParam("limit") long limit,
			@QueryParam("offset") long offset) {
		engineId = WebUtility.inputSanitizer(engineId);
		userId = WebUtility.inputSQLSanitizer(userId);
		searchTerm = WebUtility.inputSQLSanitizer(searchTerm);
		permission = WebUtility.inputSanitizer(permission);

		SecurityAdminUtils adminUtils = null;
		User user = null;
		try {
			user = ResourceUtility.getUser(request);
			adminUtils = performAdminCheck(request, user);
		} catch (IllegalAccessException e) {
			classLogger.warn("User is trying to pull all the users who use engine {} when not an admin", engineId);
			classLogger.error("Failed to retrieve engine users.", e);
			Map<String, String> errorMap = new HashMap<String, String>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 401);
		}
		Map<String, Object> ret = new HashMap<String, Object>();
		String searchParam = searchTerm != null ? searchTerm : userId;
		List<Map<String, Object>> members = adminUtils.getEngineUsers(engineId, searchParam, permission, limit, offset);
		long totalMembers = adminUtils.getEngineUsersCount(engineId, searchParam, permission);
		ret.put("totalMembers", totalMembers);
		ret.put("members", members);

		return WebUtility.getResponse(ret, 200);
	}

	/**
	 * Lists the apps and engines an engine gives a permission to, in admin mode. An
	 * app's custom reactors, or another engine's own code, use the permission in
	 * place of the signed in user's own.
	 *
	 * @param request  the request, whose session holds the admin
	 * @param engineId the engine
	 * @return one entry for each app or engine, with its id, catalog type
	 *         ({@code PROJECT} for an app) and name, its level and end date and, on
	 *         a model, its App Limit or Engine Limit; 403 for a user who is not an
	 *         admin
	 */
	@GET
	@Produces("application/json")
	@Path("getEngineDelegatedPermissions")
	public Response getEngineDelegatedPermissions(@Context HttpServletRequest request,
			@QueryParam("engineId") String engineId) {
		String id = WebUtility.inputSanitizer(engineId);
		return ResourceUtility.respondAsAdmin(request,
				"list the apps and engines engine " + id + " gives a permission to", SecurityAdminUtils::getInstance,
				(user, adminUtils) -> adminUtils.getEngineDelegatedPermissions(id));
	}

	/**
	 * Gives an app or another engine a permission on any engine, or changes the one
	 * it has, in admin mode. On a model the App Limit or Engine Limit is sent as
	 * {@code usageLimit} (JSON, empty for no limit defined); without it the grantee
	 * keeps the limit it has.
	 *
	 * @param request the request, whose session holds the admin
	 * @param form    {@code engineId}, {@code granteeEngineId},
	 *                {@code granteeEngineType} (the grantee's catalog type,
	 *                {@code PROJECT} for an app), {@code permission} (READ_ONLY or
	 *                EDIT; missing or blank keeps the level the grantee has, and is
	 *                refused when it has none), {@code endDate} (optional, an ISO
	 *                date and time with a zone; missing keeps the end date the
	 *                grantee has, and blank removes it, so the access never ends)
	 *                and {@code usageLimit} (optional)
	 * @return 200 when the permission is saved, 400 with the reason when it cannot
	 *         be, and 403 for a user who is not an admin
	 */
	@POST
	@Produces("application/json")
	@Path("setEngineDelegatedPermission")
	public Response setEngineDelegatedPermission(@Context HttpServletRequest request,
			MultivaluedMap<String, String> form) {
		String engineId = WebUtility.inputSanitizer(form.getFirst("engineId"));
		String granteeEngineId = WebUtility.inputSanitizer(form.getFirst("granteeEngineId"));
		String granteeEngineType = WebUtility.inputSanitizer(form.getFirst("granteeEngineType"));
		String permission = WebUtility.inputSanitizer(form.getFirst("permission"));
		String endDate = ResourceUtility.readEndDateOrRemoval(form.getFirst("endDate"));
		boolean givesUsageLimit = form.containsKey(USAGE_LIMIT);
		String usageLimit = form.getFirst(USAGE_LIMIT);
		return ResourceUtility.respondAsAdmin(request,
				"set the access of " + granteeEngineType + " " + granteeEngineId + " to engine " + engineId,
				SecurityAdminUtils::getInstance, (user, adminUtils) -> {
					String level = AccessPermissionEnum.requireValidLevelNameIfPresent(permission);
					if (givesUsageLimit) {
						adminUtils.setEngineDelegatedPermission(granteeEngineId, granteeEngineType, engineId, level,
								user, endDate, SecurityModelUsageLimitUtils.readJson(usageLimit));
					} else {
						adminUtils.setEngineDelegatedPermission(granteeEngineId, granteeEngineType, engineId, level,
								user, endDate);
					}
					Map<String, Object> ret = new HashMap<>();
					ret.put("success", true);
					return ret;
				});
	}

	/**
	 * Takes away the permission an engine gives an app or another engine, in admin
	 * mode. On a model the grantee's App Limit or Engine Limit goes with it.
	 *
	 * @param request the request, whose session holds the admin
	 * @param form    {@code engineId}, {@code granteeEngineId} and
	 *                {@code granteeEngineType}
	 * @return 200 when the permission is taken away, 400 with the reason when it
	 *         cannot be, and 403 for a user who is not an admin
	 */
	@POST
	@Produces("application/json")
	@Path("removeEngineDelegatedPermission")
	public Response removeEngineDelegatedPermission(@Context HttpServletRequest request,
			MultivaluedMap<String, String> form) {
		String engineId = WebUtility.inputSanitizer(form.getFirst("engineId"));
		String granteeEngineId = WebUtility.inputSanitizer(form.getFirst("granteeEngineId"));
		String granteeEngineType = WebUtility.inputSanitizer(form.getFirst("granteeEngineType"));
		return ResourceUtility.respondAsAdmin(request,
				"take away the access of " + granteeEngineType + " " + granteeEngineId + " to engine " + engineId,
				SecurityAdminUtils::getInstance, (user, adminUtils) -> {
					adminUtils.removeEngineDelegatedPermission(granteeEngineId, granteeEngineType, engineId, user);
					Map<String, Object> ret = new HashMap<>();
					ret.put("success", true);
					return ret;
				});
	}

	/**
	 * Saves new smss content for any engine, in admin mode, and opens the engine
	 * again with it. A changed {@code ENGINE_DISPLAY_NAME} is saved to the security
	 * database in admin mode too. The owner's endpoint is
	 * {@code /e-<engineId>/updateSmssFile}.
	 *
	 * @param request the request, whose session holds the admin
	 * @param form    {@code engineId}, {@code smss}, the new content of the file,
	 *                and {@code smssHash}, the hash that came with the copy edited
	 * @return 200 with the new {@code smssHash} when the content is saved, 400 with
	 *         the reason when it cannot be, 403 for a user who is not an admin, and
	 *         409 with {@code errorCode} {@code SMSS_CHANGED} when the smss changed
	 *         since that copy was read
	 */
	@POST
	@Produces("application/json")
	@Path("updateSmssFile")
	public Response updateSmssFile(@Context HttpServletRequest request, MultivaluedMap<String, String> form) {
		String requestedId = WebUtility.inputSanitizer(form.getFirst("engineId"));
		String engineId = WebUtility.safePathSegment(requestedId);
		String smss = form.getFirst("smss");
		String smssHash = form.getFirst(SmssEditCopy.SMSS_HASH);
		return ResourceUtility.respondAsAdmin(request, "update the smss of engine " + requestedId,
				SecurityAdminUtils::getInstance, (user, adminUtils) -> {
					if (engineId == null || !SecurityEngineUtils.engineExists(engineId)) {
						throw new IllegalArgumentException("Engine " + requestedId + " does not exist");
					}
					return EngineRouteResource.saveSmssFile(user, adminUtils, engineId, smss, smssHash);
				});
	}

	/**
	 * Saves changes to some of the smss values of any engine, in admin mode, and
	 * opens the engine again with them. A changed key keeps its place in the smss,
	 * a new key goes at the end, and every other line stays as it is. The owner's
	 * endpoint is {@code /e-<engineId>/updateSmssValues}.
	 *
	 * @param request the request, whose session holds the admin
	 * @param form    {@code engineId}; {@code changes}, a JSON array in the order
	 *                the changes are applied, each a {@code key} with its new
	 *                {@code value} or with {@code "remove": true}; and
	 *                {@code smssHash}, the hash that came with the copy read
	 * @return 200 with the new {@code smssHash} when the changes are saved, 400
	 *         with the reason when they cannot be, 403 for a user who is not an
	 *         admin, and 409 with {@code errorCode} {@code SMSS_CHANGED} when the
	 *         smss changed since that copy was read
	 */
	@POST
	@Produces("application/json")
	@Path("updateSmssValues")
	public Response updateSmssValues(@Context HttpServletRequest request, MultivaluedMap<String, String> form) {
		String requestedId = WebUtility.inputSanitizer(form.getFirst("engineId"));
		String engineId = WebUtility.safePathSegment(requestedId);
		String changes = form.getFirst(SmssEditCopy.CHANGES);
		String smssHash = form.getFirst(SmssEditCopy.SMSS_HASH);
		return ResourceUtility.respondAsAdmin(request, "update the smss values of engine " + requestedId,
				SecurityAdminUtils::getInstance, (user, adminUtils) -> {
					if (engineId == null || !SecurityEngineUtils.engineExists(engineId)) {
						throw new IllegalArgumentException("Engine " + requestedId + " does not exist");
					}
					return EngineRouteResource.saveSmssValues(user, adminUtils, engineId, changes, smssHash);
				});
	}

	/**
	 * Gives a person access to an engine, for an admin.
	 *
	 * @param request the request, whose session holds the admin
	 * @param form    {@code engineId}, {@code id} (the person), {@code type} (their
	 *                login type; with none, the id's sole login is used),
	 *                {@code permission} (OWNER, EDIT or READ_ONLY), {@code endDate}
	 *                (optional, an ISO date and time with a zone; missing or blank,
	 *                the access never ends) and {@code usageLimit} (optional, a
	 *                model's usage limit as JSON; missing or empty, the person gets
	 *                no limit)
	 * @return 200 when the access is given, 400 with the reason when it cannot be,
	 *         and 401 for a user who is not an admin
	 */
	@POST
	@Produces("application/json")
	@Path("addEngineUserPermission")
	public Response addEngineUserPermission(@Context HttpServletRequest request, MultivaluedMap<String, String> form) {
		Map<String, Object> ret = new HashMap<String, Object>();

		SecurityAdminUtils adminUtils = null;
		User user = null;
		String newUserId = WebUtility.inputSQLSanitizer(form.getFirst("id"));
		String newUserType = ResourceUtility.readLoginType(form.getFirst("type"));
		String engineId = WebUtility.inputSanitizer(form.getFirst("engineId"));
		try {
			user = ResourceUtility.getUser(request);
			adminUtils = performAdminCheck(request, user);
		} catch (IllegalAccessException e) {
			classLogger.warn("User is trying to add user {} to engine {} when not an admin", newUserId, engineId);
			classLogger.error("Failed to add engine user permission.", e);
			ret.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(ret, 401);
		}

		String permission = WebUtility.inputSanitizer(form.getFirst("permission"));
		String endDate = ResourceUtility.readEndDate(form.getFirst("endDate"));

		try {
			adminUtils.addEngineUser(newUserId, newUserType, engineId,
					AccessPermissionEnum.requireValidLevelName(permission), user, endDate,
					SecurityModelUsageLimitUtils.readJson(form.getFirst(USAGE_LIMIT)));
		} catch (Exception e) {
			classLogger.error("Failed to add engine user permission.", e);
			ret.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(ret, 400);
		}

		// log the operation
		classLogger.info("User has added user {} to engine {} with permission {}", newUserId, engineId, permission);
		ret.put("success", true);
		return WebUtility.getResponse(ret, 200);
	}

	/**
	 * Gives many people access to an engine, for an admin.
	 *
	 * @param request the request, whose session holds the admin
	 * @param form    {@code engineId} and {@code userpermissions}, a JSON list of
	 *                rows with {@code userid}, {@code type} (the person's login
	 *                type; with none, the id's sole login is used),
	 *                {@code permission} (OWNER, EDIT or READ_ONLY), and optionally
	 *                {@code endDate} (an ISO date and time with a zone; a row
	 *                without it gives access that never ends) and
	 *                {@code usageLimit} (a model's usage limit; a row without it
	 *                gives no limit)
	 * @return 200 when the access is given, 400 with the reason when it cannot be,
	 *         and 401 for a user who is not an admin
	 */
	@POST
	@Produces("application/json")
	@Path("addEngineUserPermissions")
	public Response addEngineUserPermissions(@Context HttpServletRequest request, MultivaluedMap<String, String> form) {
		SecurityAdminUtils adminUtils = null;
		User user = null;
		String engineId = WebUtility.inputSanitizer(form.getFirst("engineId"));
		try {
			user = ResourceUtility.getUser(request);
			adminUtils = performAdminCheck(request, user);
		} catch (IllegalAccessException e) {
			classLogger.warn("User is trying to add user permission to engine {} when not an admin", engineId);
			classLogger.error("Failed to add engine user permissions.", e);
			Map<String, String> errorMap = new HashMap<String, String>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 401);
		}

		// adding user permissions in bulk
		List<Map<String, Object>> permission = new Gson().fromJson(form.getFirst("userpermissions"), List.class);
		try {
			AccessPermissionEnum.requireValidLevelNameOnEachRow(permission);
			// users picked from the Microsoft directory may not be in the security db yet
			if (MicrosoftGraphUserLookup.isEnabled()) {
				MicrosoftGraphUserLookup.addMissingUsers(user, permission);
			}
			adminUtils.addEngineUserPermissions(engineId, permission, user);
		} catch (Exception e) {
			classLogger.error("Failed to add engine user permissions.", e);
			Map<String, String> errorMap = new HashMap<String, String>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 400);
		}

		// log the operation
		classLogger.info("User has added user permissions to engine {}", engineId);

		Map<String, Object> ret = new HashMap<String, Object>();
		ret.put("success", true);
		return WebUtility.getResponse(ret, 200);
	}

	/**
	 * Gives everyone one level on an engine, for an admin: people with no access
	 * get it, and people with access change to it.
	 *
	 * @param request the request, whose session holds the admin
	 * @param form    {@code engineId}, {@code permission} (OWNER, EDIT or
	 *                READ_ONLY) and {@code endDate} (optional, an ISO date and time
	 *                with a zone; missing or blank, the people with access keep the
	 *                end date they have and the others get access that never ends)
	 * @return 200 when the access is given, 400 with the reason when it cannot be,
	 *         and 401 for a user who is not an admin
	 */
	@POST
	@Produces("application/json")
	@Path("addAllUsers")
	public Response addAllUsers(@Context HttpServletRequest request, MultivaluedMap<String, String> form) {
		SecurityAdminUtils adminUtils = null;
		User user = null;
		String engineId = WebUtility.inputSanitizer(form.getFirst("engineId"));
		String permission = WebUtility.inputSanitizer(form.getFirst("permission"));
		String endDate = ResourceUtility.readEndDate(form.getFirst("endDate"));

		try {
			user = ResourceUtility.getUser(request);
			adminUtils = performAdminCheck(request, user);
		} catch (IllegalAccessException e) {
			classLogger.warn("User is trying to add all users to engine {} when not an admin", engineId);
			classLogger.error("Failed to add all users.", e);
			Map<String, String> errorMap = new HashMap<String, String>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 401);
		}

		try {
			adminUtils.addAllEngineUsers(engineId, AccessPermissionEnum.requireValidLevelName(permission), user,
					endDate);
		} catch (Exception e) {
			classLogger.error("Failed to add all users.", e);
			Map<String, String> errorMap = new HashMap<String, String>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 400);
		}

		// log the operation
		classLogger.info("User has added all users to engine {} with permission {}", engineId, permission);

		Map<String, Object> ret = new HashMap<String, Object>();
		ret.put("success", true);
		return WebUtility.getResponse(ret, 200);
	}

	/**
	 * Changes a person's access to an engine, for an admin.
	 *
	 * @param request the request, whose session holds the admin
	 * @param form    {@code engineId}, {@code id} (the person), {@code type} (their
	 *                login type; with none, the id's sole login is used),
	 *                {@code permission} (optional, OWNER, EDIT or READ_ONLY;
	 *                missing or blank keeps the level the person has),
	 *                {@code endDate} (optional, an ISO date and time with a zone;
	 *                missing keeps the end date the person has, and blank removes
	 *                it, so the access never ends) and {@code usageLimit}
	 *                (optional, a model's usage limit as JSON; missing keeps the
	 *                limit the person has, and empty removes it)
	 * @return 200 when the access is changed, 400 with the reason when it cannot
	 *         be, and 401 for a user who is not an admin
	 */
	@POST
	@Produces("application/json")
	@Path("editEngineUserPermission")
	public Response editEngineUserPermission(@Context HttpServletRequest request, MultivaluedMap<String, String> form) {
		Map<String, Object> ret = new HashMap<String, Object>();

		SecurityAdminUtils adminUtils = null;
		User user = null;
		String existingUserId = WebUtility.inputSQLSanitizer(form.getFirst("id"));
		String existingUserType = ResourceUtility.readLoginType(form.getFirst("type"));
		String engineId = WebUtility.inputSanitizer(form.getFirst("engineId"));
		try {
			user = ResourceUtility.getUser(request);
			adminUtils = performAdminCheck(request, user);
		} catch (IllegalAccessException e) {
			classLogger.error("Failed to update engine user permission.", e);
			classLogger.warn("User is trying to edit user {} permissions for engine {} when not an admin",
					existingUserId, engineId);
			ret.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(ret, 401);
		}

		String newPermission = WebUtility.inputSanitizer(form.getFirst("permission"));
		String endDate = ResourceUtility.readEndDateOrRemoval(form.getFirst("endDate"));

		try {
			newPermission = AccessPermissionEnum.requireValidLevelNameIfPresent(newPermission);
			if (form.containsKey(USAGE_LIMIT)) {
				adminUtils.editEngineUserPermission(existingUserId, existingUserType, engineId, newPermission, user,
						endDate, SecurityModelUsageLimitUtils.readJson(form.getFirst(USAGE_LIMIT)));
			} else {
				adminUtils.editEngineUserPermission(existingUserId, existingUserType, engineId, newPermission, user,
						endDate);
			}
		} catch (Exception e) {
			classLogger.error("Failed to update engine user permission.", e);
			ret.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(ret, 400);
		}

		// log the operation
		classLogger.info("User has edited the access of user {} to engine {}, with {}", existingUserId, engineId,
				newPermission == null ? "the level kept" : "level " + newPermission);
		ret.put("success", true);
		return WebUtility.getResponse(ret, 200);
	}

	/**
	 * Changes many people's access to an engine, for an admin.
	 *
	 * @param request the request, whose session holds the admin
	 * @param form    {@code engineId} and {@code userpermissions}, a JSON list of
	 *                rows with {@code userid}, {@code type} (the person's login
	 *                type; with none, the id's sole login is used), and optionally
	 *                {@code permission} (OWNER, EDIT or READ_ONLY; a row without it
	 *                keeps the person's level), {@code endDate} (an ISO date and
	 *                time with a zone; a row without it keeps the person's end
	 *                date, and null or blank removes it) and {@code usageLimit} (a
	 *                model's usage limit; a row without it keeps the person's
	 *                limit, and null removes it)
	 * @return 200 when the access is changed, 400 with the reason when it cannot
	 *         be, and 401 for a user who is not an admin
	 */
	@POST
	@Produces("application/json")
	@Path("editEngineUserPermissions")
	public Response editEngineUserPermissions(@Context HttpServletRequest request,
			MultivaluedMap<String, String> form) {
		User user = null;
		SecurityAdminUtils adminUtils = null;
		String engineId = WebUtility.inputSanitizer(form.getFirst("engineId"));
		try {
			user = ResourceUtility.getUser(request);
			adminUtils = performAdminCheck(request, user);
		} catch (IllegalAccessException e) {
			classLogger.error("Failed to update engine user permissions.", e);
			classLogger.warn("User is trying to edit user access permissions for engine {} when not an admin",
					engineId);
			Map<String, String> errorMap = new HashMap<String, String>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 401);
		}

		List<Map<String, Object>> requests = new Gson().fromJson(form.getFirst("userpermissions"), List.class);
		try {
			adminUtils.editEngineUserPermissions(engineId,
					AccessPermissionEnum.requireValidLevelNameOnEachRowIfPresent(requests), user);
		} catch (Exception e) {
			classLogger.error("Failed to update engine user permissions.", e);
			Map<String, String> errorMap = new HashMap<String, String>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 400);
		}

		// log the operation
		classLogger.info("User has edited user access permissions to engine {}", engineId);

		Map<String, Object> ret = new HashMap<String, Object>();
		ret.put("success", true);
		return WebUtility.getResponse(ret, 200);
	}

	/**
	 * Changes everyone with access to an engine to one level, for an admin.
	 *
	 * @param request the request, whose session holds the admin
	 * @param form    {@code engineId}, {@code permission} (OWNER, EDIT or
	 *                READ_ONLY) and {@code endDate} (optional, an ISO date and time
	 *                with a zone; missing or blank, each person keeps the end date
	 *                they have)
	 * @return 200 when the access is changed, 400 with the reason when it cannot
	 *         be, and 401 for a user who is not an admin
	 */
	@POST
	@Produces("application/json")
	@Path("updateEngineUserPermissions")
	public Response updateEngineUserPermissions(@Context HttpServletRequest request,
			MultivaluedMap<String, String> form) {
		SecurityAdminUtils adminUtils = null;
		User user = null;
		String engineId = WebUtility.inputSanitizer(form.getFirst("engineId"));
		String newPermission = WebUtility.inputSanitizer(form.getFirst("permission"));
		String endDate = ResourceUtility.readEndDate(form.getFirst("endDate"));
		try {
			user = ResourceUtility.getUser(request);
			adminUtils = performAdminCheck(request, user);
		} catch (IllegalAccessException e) {
			classLogger.error("Failed to update engine user permissions.", e);
			classLogger.warn("User is trying to edit user permissions for engine {} when not an admin", engineId);
			Map<String, String> errorMap = new HashMap<String, String>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 401);
		}

		try {
			String level = AccessPermissionEnum.requireValidLevelName(newPermission);
			adminUtils.updateEngineUserPermissions(engineId, level, user, endDate);
		} catch (Exception e) {
			classLogger.error("Failed to update engine user permissions.", e);
			Map<String, String> errorMap = new HashMap<String, String>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 400);
		}

		// log the operation
		classLogger.info("User has edited user permissions to engine {} with level {}", engineId, newPermission);

		Map<String, Object> ret = new HashMap<String, Object>();
		ret.put("success", true);
		return WebUtility.getResponse(ret, 200);
	}

	/**
	 * Remove user permission for a engine
	 *
	 * The person is {@code id}, with their login type as {@code type}; with no
	 * type, the id's sole login is used.
	 *
	 * @param request the request, whose session holds the signed in user
	 * @param form    {@code id}, {@code type} and {@code engineId}
	 * @return the response: {@code success} as true when the change was saved
	 */
	@POST
	@Produces("application/json")
	@Path("removeEngineUserPermission")
	public Response removeEngineUserPermission(@Context HttpServletRequest request,
			MultivaluedMap<String, String> form) {
		SecurityAdminUtils adminUtils = null;
		User user = null;

		String existingUserId = WebUtility.inputSQLSanitizer(form.getFirst("id"));
		String existingUserType = ResourceUtility.readLoginType(form.getFirst("type"));
		String engineId = WebUtility.inputSanitizer(form.getFirst("engineId"));

		try {
			user = ResourceUtility.getUser(request);
			adminUtils = performAdminCheck(request, user);
		} catch (IllegalAccessException e) {
			classLogger.warn("User is trying to remove user {} from having access to engine {} when not an admin",
					existingUserId, engineId);
			classLogger.error("Failed to remove engine user permission.", e);
			Map<String, String> errorMap = new HashMap<String, String>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 401);
		}

		try {
			adminUtils.removeEngineUser(existingUserId, existingUserType, engineId);
		} catch (Exception e) {
			classLogger.error("Failed to remove engine user permission.", e);
			Map<String, String> errorMap = new HashMap<String, String>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 400);
		}

		// log the operation
		classLogger.info("User has removed user {} from having access to engine {}", existingUserId, engineId);

		Map<String, Object> ret = new HashMap<String, Object>();
		ret.put("success", true);
		return WebUtility.getResponse(ret, 200);
	}

	/**
	 * Remove user permissions for a engine, in bulk
	 *
	 * {@code ids} lists the people, each a user id or an object with an {@code id}
	 * and a {@code type}, their login type; with no type, the id's sole login is
	 * used.
	 *
	 * @param request the request, whose session holds the signed in user
	 * @param form    {@code ids} as a JSON list, and {@code engineId}
	 * @return the response: {@code success} as true when the change was saved
	 */
	@POST
	@Produces("application/json")
	@Path("removeEngineUserPermissions")
	public Response removeEngineUserPermissions(@Context HttpServletRequest request,
			MultivaluedMap<String, String> form) {
		SecurityAdminUtils adminUtils = null;
		User user = null;
		String engineId = WebUtility.inputSanitizer(form.getFirst("engineId"));
		try {
			user = ResourceUtility.getUser(request);
			adminUtils = performAdminCheck(request, user);
		} catch (IllegalAccessException e) {
			classLogger.warn("User is trying to remove users from having access to engine {} when not an admin",
					engineId);
			classLogger.error("Failed to remove engine user permissions.", e);
			Map<String, String> errorMap = new HashMap<String, String>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 401);
		}
		try {
			List<Pair<String, String>> logins = ResourceUtility.readLogins(form.getFirst("ids"));
			adminUtils.removeEngineUsers(logins, engineId);
		} catch (Exception e) {
			classLogger.error("Failed to remove engine user permissions.", e);
			Map<String, String> errorMap = new HashMap<String, String>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 400);
		}

		// log the operation
		classLogger.info("User has removed users from having access to engine {}", engineId);

		Map<String, Object> ret = new HashMap<String, Object>();
		ret.put("success", true);
		return WebUtility.getResponse(ret, 200);
	}

	/**
	 * Sets whether an engine is public, as an admin.
	 *
	 * @param request the request, whose session holds the signed in user
	 * @param form    {@code engineId}, and {@code public} as true to make it
	 *                public; anything else makes it private
	 * @return the response: {@code success} as true when the change was saved
	 */
	@POST
	@Produces("application/json")
	@Path("setEngineGlobal")
	public Response setEngineGlobal(@Context HttpServletRequest request, MultivaluedMap<String, String> form) {
		SecurityAdminUtils adminUtils = null;
		User user = null;

		String engineId = WebUtility.inputSanitizer(form.getFirst("engineId"));
		boolean isPublic = Boolean.parseBoolean(form.getFirst("public"));
		String logPublic = isPublic ? "public" : "private";

		try {
			user = ResourceUtility.getUser(request);
			adminUtils = performAdminCheck(request, user);
		} catch (IllegalAccessException e) {
			classLogger.warn("User is trying to set the engine {} {} when not an admin", engineId, logPublic);
			classLogger.error("Failed to update engine global.", e);
			Map<String, String> errorMap = new HashMap<String, String>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 401);
		}

		try {
			adminUtils.setEngineGlobal(engineId, isPublic);
		} catch (Exception e) {
			classLogger.error("Failed to update engine global.", e);
			Map<String, String> errorRet = new HashMap<String, String>();
			errorRet.put(Constants.ERROR_MESSAGE, "An unexpected error happened. Please try again.");
			return WebUtility.getResponse(errorRet, 500);
		}

		// log the operation
		classLogger.info("User has set the engine {} {}", engineId, logPublic.trim());

		Map<String, Object> ret = new HashMap<String, Object>();
		ret.put("success", true);
		return WebUtility.getResponse(ret, 200);
	}

	/**
	 * Sets whether an engine is discoverable to everyone on this SEMOSS instance,
	 * as an admin. People with no access can see a discoverable engine and ask for
	 * access.
	 *
	 * @param request the request, whose session holds the signed in user
	 * @param form    {@code engineId}, and {@code discoverable} as true to make it
	 *                discoverable; anything else makes it not discoverable
	 * @return the response: {@code success} as true when the change was saved
	 */
	@POST
	@Produces("application/json")
	@Path("setEngineDiscoverable")
	public Response setEngineDiscoverable(@Context HttpServletRequest request, MultivaluedMap<String, String> form) {
		SecurityAdminUtils adminUtils = null;
		User user = null;

		String engineId = WebUtility.inputSanitizer(form.getFirst("engineId"));
		boolean isDiscoverable = Boolean.parseBoolean(form.getFirst("discoverable"));
		String logDiscoverable = isDiscoverable ? "discoverable" : "not discoverable";

		try {
			user = ResourceUtility.getUser(request);
			adminUtils = performAdminCheck(request, user);
		} catch (IllegalAccessException e) {
			classLogger.warn("User is trying to set the engine {} {} when not an admin", engineId, logDiscoverable);
			classLogger.error("Failed to update engine discoverable.", e);
			Map<String, String> errorMap = new HashMap<String, String>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 401);
		}

		try {
			adminUtils.setEngineDiscoverable(engineId, isDiscoverable);
		} catch (Exception e) {
			classLogger.error("Failed to update engine discoverable.", e);
			Map<String, String> errorRet = new HashMap<String, String>();
			errorRet.put(Constants.ERROR_MESSAGE, "An unexpected error happened. Please try again.");
			return WebUtility.getResponse(errorRet, 500);
		}

		// log the operation
		classLogger.info("User has set the engine {} {}", engineId, logDiscoverable.trim());

		Map<String, Object> ret = new HashMap<String, Object>();
		ret.put("success", true);
		return WebUtility.getResponse(ret, 200);
	}

	/**
	 * Get users with no access to a given engine
	 *
	 * @param request       the request, whose session holds the signed in user
	 * @param engineId      the engine
	 * @param searchTerm    text to find in the id, name, username or email; null or
	 *                      blank for no search
	 * @param limit         the most people to return, or 0 or less for all; in the
	 *                      Microsoft directory, the page size
	 * @param offset        the people to skip; in the Microsoft directory, 0 starts
	 *                      the search and anything else continues it
	 * @param msGraphLookup whether to search the Microsoft directory instead of the
	 *                      accounts in SEMOSS; null or blank searches it when it is
	 *                      available, and a server without it searches the accounts
	 * @return the response: a row for each person with no access, with their id,
	 *         login type, username, name and email
	 */
	@GET
	@Produces("application/json")
	@Path("getEngineUsersNoCredentials")
	public Response getEngineUsersNoCredentials(@Context HttpServletRequest request,
			@QueryParam("engineId") String engineId, @QueryParam("searchTerm") String searchTerm,
			@QueryParam("limit") long limit, @QueryParam("offset") long offset,
			@QueryParam(MicrosoftGraphUserLookup.LOOKUP_PARAM) String msGraphLookup) {
		engineId = WebUtility.inputSanitizer(engineId);
		searchTerm = WebUtility.inputSQLSanitizer(searchTerm);

		SecurityAdminUtils adminUtils = null;
		User user = null;
		try {
			user = ResourceUtility.getUser(request);
			adminUtils = performAdminCheck(request, user);
		} catch (IllegalAccessException e) {
			classLogger.warn("User is trying to get all users when not an admin");
			classLogger.error("Failed to retrieve engine users no credentials.", e);
			Map<String, String> errorMap = new HashMap<String, String>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 401);
		}

		// when the directory is not used
		// then we will look at our security db
		if (!MicrosoftGraphUserLookup.useDirectory(msGraphLookup)) {
			List<Map<String, Object>> ret = adminUtils.getEngineUsersNoCredentials(engineId, searchTerm, limit, offset);
			return WebUtility.getResponse(ret, 200);
		}

		try {
			List<Map<String, Object>> filteredUsers = MsGraphUtility.getEngineUsers(request, user, engineId, searchTerm,
					limit, offset, true);
			return WebUtility.getResponse(filteredUsers, 200);
		} catch (IllegalAccessException e) {
			Map<String, String> errorMap = new HashMap<>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 400);
		} catch (Exception e) {
			classLogger.error("Failed to retrieve engine users no credentials.", e);
			Map<String, String> errorMap = new HashMap<>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 500);
		}
	}

	/**
	 * Approves requests for access to an engine, for an admin.
	 *
	 * @param request the request, whose session holds the admin
	 * @param form    {@code engineId}, {@code requests}, a JSON list of rows with
	 *                {@code requestid}, {@code userid}, {@code type} (the person's
	 *                login type) and {@code permission} (OWNER, EDIT or READ_ONLY),
	 *                and {@code endDate} (optional, for everyone in
	 *                {@code requests}, an ISO date and time with a zone; missing,
	 *                the people with access keep the end date they have and the
	 *                others get access that never ends; blank gives everyone access
	 *                that never ends)
	 * @return 200 when the requests are approved, 400 with the reason when they
	 *         cannot be, and 401 for a user who is not an admin
	 */
	@POST
	@Produces("application/json")
	@Path("approveEngineUserAccessRequest")
	public Response approveEngineUserAccessRequest(@Context HttpServletRequest request,
			MultivaluedMap<String, String> form) {
		SecurityAdminUtils adminUtils = null;

		User user = null;
		String engineId = WebUtility.inputSanitizer(form.getFirst("engineId"));
		String endDate = ResourceUtility.readEndDateOrRemoval(form.getFirst("endDate"));
		try {
			user = ResourceUtility.getUser(request);
			adminUtils = performAdminCheck(request, user);
		} catch (IllegalAccessException e) {
			classLogger.warn("User is trying to approve user request for permission to engine {} when not an admin",
					engineId);
			classLogger.error("Failed to approve engine user access request.", e);
			Map<String, String> errorMap = new HashMap<String, String>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 401);
		}

		// adding user permissions and updating user access requests in bulk
		List<Map<String, Object>> requests = new Gson().fromJson(form.getFirst("requests"), List.class);
		try {
			AccessToken token = user.getAccessToken(user.getPrimaryLogin());
			String userId = token.getId();
			String userType = token.getProvider().toString();
			AccessPermissionEnum.requireValidLevelNameOnEachRow(requests);
			adminUtils.approveEngineUserAccessRequests(userId, userType, engineId, requests, endDate);
		} catch (Exception e) {
			classLogger.error("Failed to approve engine user access request.", e);
			Map<String, String> errorMap = new HashMap<String, String>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 400);
		}

		// log the operation
		classLogger.info("User has approved user access requests and added user permissions to engine {}", engineId);

		Map<String, Object> ret = new HashMap<String, Object>();
		ret.put("success", true);
		return WebUtility.getResponse(ret, 200);
	}

	/**
	 * Denies requests for access to an engine, as an admin. They are marked as
	 * denied by the primary login of the admin.
	 *
	 * @param request the request, whose session holds the signed in user
	 * @param form    {@code engineId}, and the ids of the requests as a JSON list
	 *                in {@code requestIds}
	 * @return the response: {@code success} as true when the change was saved
	 */
	@POST
	@Produces("application/json")
	@Path("denyEngineUserAccessRequest")
	public Response denyEngineUserAccessRequest(@Context HttpServletRequest request,
			MultivaluedMap<String, String> form) {
		SecurityAdminUtils adminUtils = null;

		User user = null;
		String engineId = WebUtility.inputSanitizer(form.getFirst("engineId"));
		try {
			user = ResourceUtility.getUser(request);
			adminUtils = performAdminCheck(request, user);
		} catch (IllegalAccessException e) {
			classLogger.warn("User is trying to deny user request for permission to engine {} when not an admin",
					engineId);
			classLogger.error("Failed to deny engine user access request.", e);
			Map<String, String> errorMap = new HashMap<String, String>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 401);
		}

		// updating user access requests in bulk
		List<String> requestIds = new Gson().fromJson(form.getFirst("requestIds"), List.class);
		requestIds = WebUtility.inputSQLSanitizer(requestIds);
		try {
			AccessToken token = user.getAccessToken(user.getPrimaryLogin());
			String userId = token.getId();
			String userType = token.getProvider().toString();
			adminUtils.denyEngineUserAccessRequests(userId, userType, engineId, requestIds);
		} catch (Exception e) {
			classLogger.error("Failed to deny engine user access request.", e);
			Map<String, String> errorMap = new HashMap<String, String>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 400);
		}

		// log the operation
		classLogger.info("User has denied user access requests to engine {}", engineId);

		Map<String, Object> ret = new HashMap<String, Object>();
		ret.put("success", true);
		return WebUtility.getResponse(ret, 200);
	}

}
