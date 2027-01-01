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
import prerna.auth.utils.CatalogAdminSettings;
import prerna.auth.utils.CatalogAdminSettings.Operation;
import prerna.auth.utils.SecurityAdminUtils;
import prerna.auth.utils.SecurityEngineUtils;
import prerna.auth.utils.SecurityModelUsageLimitUtils;
import prerna.graph.utility.MsGraphUtility;
import prerna.io.connector.ms.MicrosoftGraphUserLookup;
import prerna.om.Insight;
import prerna.reactor.security.MyEnginesReactor;
import prerna.sablecc2.om.GenRowStruct;
import prerna.sablecc2.om.PixelDataType;
import prerna.sablecc2.om.ReactorKeysEnum;
import prerna.sablecc2.om.nounmeta.NounMetadata;
import prerna.semoss.web.services.local.ResourceUtility;
import prerna.web.services.util.WebUtility;

@Path("/auth/engine")
@PermitAll
public class EngineAuthorizationResource {

	private static final String ADMINS_ONLY = "This functionality is limited to only admins";
	/**
	 * The form field for a model usage limit, as JSON, empty for no limit defined.
	 * An edit without it keeps the person's limit.
	 */
	private static final String USAGE_LIMIT = "usageLimit";

	@Context
	protected ServletContext context;

	/**
	 * Get the engines the user has access to
	 *
	 * @param request             the request, whose session holds the signed in
	 *                            user
	 * @param engineFilter        keep only these engine ids; null or empty for
	 *                            every engine
	 * @param engineTypes         keep only the engines of these types; null or
	 *                            empty for every type
	 * @param searchTerm          keep only the engines whose id, name, or display
	 *                            name matches; null or blank for no search
	 * @param limit               the most engines to return, or null for no limit
	 * @param offset              how many engines to skip, or null for none
	 * @param favoritesOnly       true to keep only the favorites of the user
	 * @param metaKeys            the metadata keys to add to each engine; null or
	 *                            empty for all of them, and markdown is never added
	 * @param noMeta              true to leave the metadata out
	 * @param includeUserTracking true to add how many upvotes each engine has and
	 *                            whether the user gave one, when user tracking is
	 *                            on
	 * @return the response: one map per engine, with its details and metadata, and
	 *         the user's level on it
	 */
	@GET
	@Produces("application/json")
	@Path("getEngines")
	public Response getEngines(@Context HttpServletRequest request, @QueryParam("engineId") List<String> engineFilter,
			@QueryParam("engineTypes") List<String> engineTypes, @QueryParam("filterWord") String searchTerm,
			@QueryParam("limit") Integer limit, @QueryParam("offset") Integer offset,
			@QueryParam("onlyFavorites") Boolean favoritesOnly, @QueryParam("metaKeys") List<String> metaKeys,
//			@QueryParam("metaFilters") Map<String, Object> metaFilters,
			@QueryParam("noMeta") Boolean noMeta, @QueryParam("userT") Boolean includeUserTracking) {
		String term = WebUtility.inputSQLSanitizer(searchTerm);
		List<String> engines = WebUtility.inputSanitizer(engineFilter);
		List<String> types = WebUtility.inputSanitizer(engineTypes);
		List<String> keys = WebUtility.inputSanitizer(metaKeys);
		return ResourceUtility.respond(request, "list the engines they can access", user -> {
			// MyEnginesReactor runs directly, not through a pixel: a throwaway
			// insight carries the user, and each filter sent becomes one of its inputs
			MyEnginesReactor reactor = new MyEnginesReactor();
			reactor.In();
			Insight temp = new Insight();
			temp.setUser(user);
			reactor.setInsight(temp);
			String filterWord = WebUtility.inputSQLSanitizer(term);
			if (filterWord != null) {
				GenRowStruct struct = new GenRowStruct();
				struct.add(new NounMetadata(filterWord, PixelDataType.CONST_STRING));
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
			if (favoritesOnly != null) {
				GenRowStruct struct = new GenRowStruct();
				struct.add(new NounMetadata(favoritesOnly, PixelDataType.BOOLEAN));
				reactor.getNounStore().addNoun(ReactorKeysEnum.ONLY_FAVORITES.getKey(), struct);
			}
			if (engines != null && !engines.isEmpty()) {
				GenRowStruct struct = new GenRowStruct();
				for (String engine : engines) {
					struct.add(new NounMetadata(engine, PixelDataType.CONST_STRING));
				}
				reactor.getNounStore().addNoun(ReactorKeysEnum.ENGINE.getKey(), struct);
			}
			if (types != null && !types.isEmpty()) {
				GenRowStruct struct = new GenRowStruct();
				for (String eType : types) {
					struct.add(new NounMetadata(eType, PixelDataType.CONST_STRING));
				}
				reactor.getNounStore().addNoun(ReactorKeysEnum.ENGINE_TYPE.getKey(), struct);
			}
			if (keys != null && !keys.isEmpty()) {
				GenRowStruct struct = new GenRowStruct();
				for (String metaK : keys) {
					struct.add(new NounMetadata(metaK, PixelDataType.CONST_STRING));
				}
				reactor.getNounStore().addNoun(ReactorKeysEnum.META_KEYS.getKey(), struct);
			}
//			if(metaFilters != null) {
//				GenRowStruct struct = new GenRowStruct();
//				struct.add(new NounMetadata(metaFilters, PixelDataType.MAP));
//				reactor.getNounStore().addNoun(ReactorKeysEnum.META_FILTERS.getKey(), struct);
//			}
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

			return reactor.execute().getValue();
		});
	}

	/**
	 * Lists the engines the user has access to, with the filters sent as a form. It
	 * takes a filter on metadata, {@code metaFilters}, as a JSON object of metadata
	 * keys and values.
	 *
	 * @param request the request, whose session holds the signed in user and whose
	 *                form holds the filters: filterWord, limit, offset, engineId,
	 *                engineTypes, metaKeys, metaFilters, noMeta and userT
	 * @return the response: one map per engine, with its details and metadata, and
	 *         the user's level on it
	 */
	@POST
	@Produces("application/json")
	@Path("getEngines")
	public Response getEnginesPOST(@Context HttpServletRequest request) {
		return ResourceUtility.respond(request, "list the engines they can access", user -> {
			MyEnginesReactor reactor = new MyEnginesReactor();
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
					struct.add(new NounMetadata(WebUtility.inputSanitizer(engine), PixelDataType.CONST_STRING));
				}
				reactor.getNounStore().addNoun(ReactorKeysEnum.ENGINE.getKey(), struct);
			}
			if (parameterMap.containsKey("engineTypes") && parameterMap.get("engineTypes") != null
					&& parameterMap.get("engineTypes").length > 0) {
				GenRowStruct struct = new GenRowStruct();
				String[] engineTypes = parameterMap.get("engineTypes");
				for (String eType : engineTypes) {
					struct.add(new NounMetadata(WebUtility.inputSanitizer(eType), PixelDataType.CONST_STRING));
				}
				reactor.getNounStore().addNoun(ReactorKeysEnum.ENGINE_TYPE.getKey(), struct);
			}
			if (parameterMap.containsKey("metaKeys") && parameterMap.get("metaKeys") != null
					&& parameterMap.get("metaKeys").length > 0) {
				GenRowStruct struct = new GenRowStruct();
				String[] metaKeys = parameterMap.get("metaKeys");
				for (String metaK : metaKeys) {
					struct.add(new NounMetadata(WebUtility.inputSanitizer(metaK), PixelDataType.CONST_STRING));
				}
				reactor.getNounStore().addNoun(ReactorKeysEnum.META_KEYS.getKey(), struct);
			}
			if (parameterMap.containsKey("metaFilters") && parameterMap.get("metaFilters") != null
					&& parameterMap.get("metaFilters").length > 0) {
				Map<String, Object> metaFilters = new Gson()
						.fromJson(WebUtility.jsonSanitizer(parameterMap.get("metaFilters")[0]), Map.class);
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

			return reactor.execute().getValue();
		});
	}

	/**
	 * Gets the signed in user's current level on an engine, which they have
	 * directly, through a team or because it is public.
	 *
	 * @param request  the request, whose session holds the signed in user
	 * @param engineId the engine
	 * @return the response: the level's name as {@code permission}, or {@code
	 *         DISCOVERABLE} when the user has none and the engine is discoverable;
	 *         an error when neither is so
	 */
	@GET
	@Produces("application/json")
	@Path("getUserEnginePermission")
	public Response getUserEnginePermission(@Context HttpServletRequest request,
			@QueryParam("engineId") String engineId) {
		String engine = WebUtility.inputSanitizer(engineId);
		String action = "read their permission on engine " + engine;
		return ResourceUtility.respond(request, action, user -> {
			AccessPermissionEnum level = SecurityEngineUtils.getCurrentUserEngineLevel(user, engine);
			String permission = level == null ? null : level.getLevelName();
			if (permission == null) {
				// are you discoverable?
				if (SecurityEngineUtils.engineIsDiscoverable(engine)) {
					permission = "DISCOVERABLE";
				} else {
					throw new IllegalAccessException("User does not have access to this engine");
				}
			}

			Map<String, String> ret = new HashMap<>();
			ret.put("permission", permission);
			return ret;
		});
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
		String engine = WebUtility.inputSanitizer(engineId);
		String member = WebUtility.inputSQLSanitizer(userId);
		String term = WebUtility.inputSQLSanitizer(searchTerm);
		String level = WebUtility.inputSanitizer(permission);
		// One search serves both: the search term wins over userId, and either one
		// matches a user's id, name, username or email
		String searchParam = term != null ? term : member;
		return ResourceUtility.respond(request, "list the users of engine " + engine, user -> {
			List<Map<String, Object>> members = SecurityEngineUtils.getEngineUsers(user, engine, searchParam, level,
					limit, offset);
			long totalMembers = SecurityEngineUtils.getEngineUsersCount(user, engine, searchParam, level);
			Map<String, Object> ret = new HashMap<>();
			ret.put("totalMembers", totalMembers);
			ret.put("members", members);
			return ret;
		});
	}

	/**
	 * Gives a person access to an engine. Only a model's owners give a usage limit.
	 *
	 * @param request the request, whose session holds the user
	 * @param form    {@code engineId}, {@code id} (the person), {@code type} (their
	 *                login type; with none, the id's sole login is used),
	 *                {@code permission} (OWNER, EDIT or READ_ONLY), {@code endDate}
	 *                (optional, an ISO date and time with a zone; missing or blank,
	 *                the access never ends) and {@code usageLimit} (optional, a
	 *                model's usage limit as JSON; missing or empty, the person gets
	 *                no limit)
	 * @return 200 when the access is given, 400 with the reason when it cannot be,
	 *         and 403 for a user who may not give it
	 */
	@POST
	@Produces("application/json")
	@Path("addEngineUserPermission")
	public Response addEngineUserPermission(@Context HttpServletRequest request, MultivaluedMap<String, String> form) {
		String engineId = WebUtility.inputSanitizer(form.getFirst("engineId"));
		String newUserId = WebUtility.inputSQLSanitizer(form.getFirst("id"));
		String newUserType = ResourceUtility.readLoginType(form.getFirst("type"));
		String permission = WebUtility.inputSanitizer(form.getFirst("permission"));
		String endDate = ResourceUtility.readEndDate(form.getFirst("endDate"));

		String usageLimit = form.getFirst(USAGE_LIMIT);
		return ResourceUtility.respond(request, "add user " + newUserId + " to engine " + engineId, user -> {
			// SecurityEngineUtils leaves the admin-only add setting to its endpoints,
			// so it is checked here, by the engine's type; the user's own level on
			// the engine is checked when the change is saved
			if (CatalogAdminSettings.adminOnlyForEngine(engineId, Operation.ADD_ACCESS)
					&& !SecurityAdminUtils.userIsAdmin(user)) {
				throw new IllegalAccessException(ADMINS_ONLY);
			}
			String level = AccessPermissionEnum.requireValidLevelName(permission);
			SecurityEngineUtils.addEngineUser(user, newUserId, newUserType, engineId, level, endDate,
					SecurityModelUsageLimitUtils.readJson(usageLimit));
			Map<String, Object> ret = new HashMap<>();
			ret.put("success", true);
			return ret;
		});
	}

	/**
	 * Gives many people access to an engine. Only a model's owners give a usage
	 * limit.
	 *
	 * @param request the request, whose session holds the user
	 * @param form    {@code engineId} and {@code userpermissions}, a JSON list of
	 *                rows with {@code userid}, {@code type} (the person's login
	 *                type; with none, the id's sole login is used),
	 *                {@code permission} (OWNER, EDIT or READ_ONLY), and optionally
	 *                {@code endDate} (an ISO date and time with a zone; a row
	 *                without it gives access that never ends) and
	 *                {@code usageLimit} (a model's usage limit; a row without it
	 *                gives no limit)
	 * @return 200 when the access is given, 400 with the reason when it cannot be,
	 *         and 403 for a user who may not give access to the engine
	 */
	@POST
	@Produces("application/json")
	@Path("addEngineUserPermissions")
	public Response addEngineUserPermissions(@Context HttpServletRequest request, MultivaluedMap<String, String> form) {
		String engineId = WebUtility.inputSanitizer(form.getFirst("engineId"));
		return ResourceUtility.respond(request, "add users to engine " + engineId, user -> {
			if (CatalogAdminSettings.adminOnlyForEngine(engineId, Operation.ADD_ACCESS)
					&& !SecurityAdminUtils.userIsAdmin(user)) {
				throw new IllegalAccessException(ADMINS_ONLY);
			}
			// adding user permissions in bulk
			List<Map<String, Object>> permission = AccessPermissionEnum
					.requireValidLevelNameOnEachRow(new Gson().fromJson(form.getFirst("userpermissions"), List.class));
			// users picked from the Microsoft directory may not be in the security db yet
			if (MicrosoftGraphUserLookup.isEnabled()) {
				MicrosoftGraphUserLookup.addMissingUsers(user, permission);
			}

			// now add the permission
			SecurityEngineUtils.addEngineUserPermissions(user, engineId, permission);
			Map<String, Object> ret = new HashMap<>();
			ret.put("success", true);
			return ret;
		});
	}

	/**
	 * Changes a person's access to an engine. Only a model's owners change a usage
	 * limit.
	 *
	 * @param request the request, whose session holds the user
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
	 *         be, and 403 for a user who may not change it
	 */
	@POST
	@Produces("application/json")
	@Path("editEngineUserPermission")
	public Response editEngineUserPermission(@Context HttpServletRequest request, MultivaluedMap<String, String> form) {
		String engineId = WebUtility.inputSanitizer(form.getFirst("engineId"));
		String existingUserId = WebUtility.inputSQLSanitizer(form.getFirst("id"));
		String existingUserType = ResourceUtility.readLoginType(form.getFirst("type"));
		String newPermission = WebUtility.inputSanitizer(form.getFirst("permission"));
		String endDate = ResourceUtility.readEndDateOrRemoval(form.getFirst("endDate"));

		// Whether the field was sent at all picks the save: an empty value removes
		// the limit, and a form without the field keeps it
		boolean usageLimitSent = form.containsKey(USAGE_LIMIT);
		String usageLimit = form.getFirst(USAGE_LIMIT);
		return ResourceUtility.respond(request, "edit user " + existingUserId + " on engine " + engineId, user -> {
			if (CatalogAdminSettings.adminOnlyForEngine(engineId, Operation.ADD_ACCESS)
					&& !SecurityAdminUtils.userIsAdmin(user)) {
				throw new IllegalAccessException(ADMINS_ONLY);
			}
			String level = AccessPermissionEnum.requireValidLevelNameIfPresent(newPermission);
			if (usageLimitSent) {
				SecurityEngineUtils.editEngineUserPermission(user, existingUserId, existingUserType, engineId, level,
						endDate, SecurityModelUsageLimitUtils.readJson(usageLimit));
			} else {
				SecurityEngineUtils.editEngineUserPermission(user, existingUserId, existingUserType, engineId, level,
						endDate);
			}
			Map<String, Object> ret = new HashMap<>();
			ret.put("success", true);
			return ret;
		});
	}

	/**
	 * Changes many people's access to an engine. Only a model's owners change a
	 * usage limit.
	 *
	 * @param request the request, whose session holds the user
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
	 *         be, and 403 for a user who may not change access to the engine
	 */
	@POST
	@Produces("application/json")
	@Path("editEngineUserPermissions")
	public Response editEngineUserPermissions(@Context HttpServletRequest request,
			MultivaluedMap<String, String> form) {
		String engineId = WebUtility.inputSanitizer(form.getFirst("engineId"));
		return ResourceUtility.respond(request, "edit user permissions on engine " + engineId, user -> {
			if (CatalogAdminSettings.adminOnlyForEngine(engineId, Operation.ADD_ACCESS)
					&& !SecurityAdminUtils.userIsAdmin(user)) {
				throw new IllegalAccessException(ADMINS_ONLY);
			}
			List<Map<String, Object>> requests = new Gson().fromJson(form.getFirst("userpermissions"), List.class);
			SecurityEngineUtils.editEngineUserPermissions(user, engineId,
					AccessPermissionEnum.requireValidLevelNameOnEachRowIfPresent(requests));
			Map<String, Object> ret = new HashMap<>();
			ret.put("success", true);
			return ret;
		});
	}

	/**
	 * Remove user permission for an engine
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
		String existingUserId = WebUtility.inputSQLSanitizer(form.getFirst("id"));
		String existingUserType = ResourceUtility.readLoginType(form.getFirst("type"));
		String engineId = WebUtility.inputSanitizer(form.getFirst("engineId"));
		String action = "remove user " + existingUserId + " from engine " + engineId;
		return ResourceUtility.respond(request, action, user -> {
			if (CatalogAdminSettings.adminOnlyForEngine(engineId, Operation.ADD_ACCESS)
					&& !SecurityAdminUtils.userIsAdmin(user)) {
				throw new IllegalAccessException(ADMINS_ONLY);
			}
			SecurityEngineUtils.removeEngineUser(user, existingUserId, existingUserType, engineId);
			Map<String, Object> ret = new HashMap<>();
			ret.put("success", true);
			return ret;
		});
	}

	/**
	 * Remove user permissions for an engine, in bulk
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
		String engineId = WebUtility.inputSanitizer(form.getFirst("engineId"));
		return ResourceUtility.respond(request, "remove users from engine " + engineId, user -> {
			List<Pair<String, String>> logins = ResourceUtility.readLogins(form.getFirst("ids"));
			if (CatalogAdminSettings.adminOnlyForEngine(engineId, Operation.ADD_ACCESS)
					&& !SecurityAdminUtils.userIsAdmin(user)) {
				throw new IllegalAccessException(ADMINS_ONLY);
			}
			SecurityEngineUtils.removeEngineUsers(user, logins, engineId);
			Map<String, Object> ret = new HashMap<>();
			ret.put("success", true);
			return ret;
		});
	}

	/**
	 * Lists the apps and engines an engine gives a permission to. An app's custom
	 * reactors, or another engine's own code, use the permission in place of the
	 * signed in user's own. The engine's editors and owners list them.
	 *
	 * @param request  the request, whose session holds the user
	 * @param engineId the engine
	 * @return one entry for each app or engine, with its id, catalog type
	 *         ({@code PROJECT} for an app) and name, its level and end date and, on
	 *         a model, its App Limit or Engine Limit; 403 for a user who cannot
	 *         edit the engine
	 */
	@GET
	@Produces("application/json")
	@Path("getEngineDelegatedPermissions")
	public Response getEngineDelegatedPermissions(@Context HttpServletRequest request,
			@QueryParam("engineId") String engineId) {
		String id = WebUtility.inputSanitizer(engineId);
		return ResourceUtility.respond(request, "list the apps and engines engine " + id + " gives a permission to",
				user -> SecurityEngineUtils.getEngineDelegatedPermissions(user, id));
	}

	/**
	 * Gives an app or another engine a permission on an engine, or changes the one
	 * it has, so the app's custom reactors or the other engine's own code can use
	 * the engine for people who have no access to it. Only the engine's owners can.
	 * On a model the App Limit or Engine Limit is sent as {@code usageLimit} (JSON,
	 * empty for no limit defined); without it the grantee keeps the limit it has.
	 *
	 * @param request the request, whose session holds the user
	 * @param form    {@code engineId}, {@code granteeEngineId},
	 *                {@code granteeEngineType} (the grantee's catalog type,
	 *                {@code PROJECT} for an app), {@code permission} (READ_ONLY or
	 *                EDIT; missing or blank keeps the level the grantee has, and is
	 *                refused when it has none), {@code endDate} (optional, an ISO
	 *                date and time with a zone; missing keeps the end date the
	 *                grantee has, and blank removes it, so the access never ends)
	 *                and {@code usageLimit} (optional)
	 * @return 200 when the permission is saved, 400 with the reason when it cannot
	 *         be, and 403 for a user who is not an owner of the engine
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
		String action = "set the access of " + granteeEngineType + " " + granteeEngineId + " to engine " + engineId;
		return ResourceUtility.respond(request, action, user -> {
			// The owner check and the admin-only add setting are both applied when
			// SecurityEngineUtils saves the change
			String level = AccessPermissionEnum.requireValidLevelNameIfPresent(permission);
			if (givesUsageLimit) {
				SecurityEngineUtils.setEngineDelegatedPermission(user, granteeEngineId, granteeEngineType, engineId,
						level, endDate, SecurityModelUsageLimitUtils.readJson(usageLimit));
			} else {
				SecurityEngineUtils.setEngineDelegatedPermission(user, granteeEngineId, granteeEngineType, engineId,
						level, endDate);
			}
			Map<String, Object> ret = new HashMap<>();
			ret.put("success", true);
			return ret;
		});
	}

	/**
	 * Takes away the permission an engine gives an app or another engine. Only the
	 * engine's owners can. On a model the grantee's App Limit or Engine Limit goes
	 * with it.
	 *
	 * @param request the request, whose session holds the user
	 * @param form    {@code engineId}, {@code granteeEngineId} and
	 *                {@code granteeEngineType}
	 * @return 200 when the permission is taken away, 400 with the reason when it
	 *         cannot be, and 403 for a user who is not an owner of the engine
	 */
	@POST
	@Produces("application/json")
	@Path("removeEngineDelegatedPermission")
	public Response removeEngineDelegatedPermission(@Context HttpServletRequest request,
			MultivaluedMap<String, String> form) {
		String engineId = WebUtility.inputSanitizer(form.getFirst("engineId"));
		String granteeEngineId = WebUtility.inputSanitizer(form.getFirst("granteeEngineId"));
		String granteeEngineType = WebUtility.inputSanitizer(form.getFirst("granteeEngineType"));
		String action = "take away the access of " + granteeEngineType + " " + granteeEngineId + " to engine "
				+ engineId;
		return ResourceUtility.respond(request, action, user -> {
			SecurityEngineUtils.removeEngineDelegatedPermission(user, granteeEngineId, granteeEngineType, engineId);
			Map<String, Object> ret = new HashMap<>();
			ret.put("success", true);
			return ret;
		});
	}

	/**
	 * Sets whether an engine is public, which lets everyone on this SEMOSS instance
	 * read it. Only an owner of the engine can, and the catalog settings can limit
	 * it to admins.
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
		String engineId = WebUtility.inputSanitizer(form.getFirst("engineId"));
		boolean isPublic = Boolean.parseBoolean(form.getFirst("public"));
		String action = "make engine " + engineId + (isPublic ? " public" : " private");
		return ResourceUtility.respond(request, action, user -> {
			if (CatalogAdminSettings.adminOnlyForEngine(engineId, Operation.SET_PUBLIC)
					&& !SecurityAdminUtils.userIsAdmin(user)) {
				throw new IllegalAccessException(ADMINS_ONLY);
			}
			SecurityEngineUtils.setEngineGlobal(user, engineId, isPublic);
			Map<String, Object> ret = new HashMap<>();
			ret.put("success", true);
			return ret;
		});
	}

	/**
	 * Sets whether an engine is discoverable, which lets people on this SEMOSS
	 * instance with no access see it and ask for access. Only an owner of the
	 * engine can, and the catalog settings can limit it to admins.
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
		String engineId = WebUtility.inputSanitizer(form.getFirst("engineId"));
		boolean isDiscoverable = Boolean.parseBoolean(form.getFirst("discoverable"));
		String action = "make engine " + engineId + (isDiscoverable ? " discoverable" : " not discoverable");
		return ResourceUtility.respond(request, action, user -> {
			if (CatalogAdminSettings.adminOnlyForEngine(engineId, Operation.SET_DISCOVERABLE)
					&& !SecurityAdminUtils.userIsAdmin(user)) {
				throw new IllegalAccessException(ADMINS_ONLY);
			}
			SecurityEngineUtils.setEngineDiscoverable(user, engineId, isDiscoverable);
			Map<String, Object> ret = new HashMap<>();
			ret.put("success", true);
			return ret;
		});
	}

	/**
	 * Shows or hides an engine in the signed in user's own list. Nobody else's list
	 * changes.
	 *
	 * @param request the request, whose session holds the signed in user
	 * @param form    {@code engineId}, and {@code visibility} as true to show it;
	 *                anything else hides it
	 * @return the response: true when the choice was saved
	 */
	@POST
	@Produces("application/json")
	@Path("setEngineVisibility")
	public Response setEngineVisibility(@Context HttpServletRequest request, MultivaluedMap<String, String> form) {
		String engineId = WebUtility.inputSanitizer(form.getFirst("engineId"));
		boolean visible = Boolean.parseBoolean(form.getFirst("visibility"));
		String action = (visible ? "show" : "hide") + " engine " + engineId;
		return ResourceUtility.respond(request, action, user -> {
			SecurityEngineUtils.setEngineVisibility(user, engineId, visible);
			return true;
		});
	}

	/**
	 * Adds an engine to the favorites of the signed in user, or takes it out of
	 * them.
	 *
	 * @param request the request, whose session holds the signed in user
	 * @param form    {@code engineId}, and {@code isFavorite} as true to add it;
	 *                anything else takes it out
	 * @return the response: true when the choice was saved
	 */
	@POST
	@Produces("application/json")
	@Path("setEngineFavorite")
	public Response setEngineFavorite(@Context HttpServletRequest request, MultivaluedMap<String, String> form) {
		String engineId = WebUtility.inputSanitizer(form.getFirst("engineId"));
		boolean isFavorite = Boolean.parseBoolean(form.getFirst("isFavorite"));
		String action = (isFavorite ? "favorite" : "unfavorite") + " engine " + engineId;
		return ResourceUtility.respond(request, action, user -> {
			SecurityEngineUtils.setEngineFavorite(user, engineId, isFavorite);
			return true;
		});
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
		String engine = WebUtility.inputSanitizer(engineId);
		String term = WebUtility.inputSQLSanitizer(searchTerm);
		return ResourceUtility.respond(request, "find people to add to engine " + engine, user -> {
			// when the directory is not used
			// then we will look at our security db
			if (!MicrosoftGraphUserLookup.useDirectory(msGraphLookup)) {
				return SecurityEngineUtils.getEngineUsersNoCredentials(user, engine, term, limit, offset);
			}
			return MsGraphUtility.getEngineUsers(request, user, engine, term, limit, offset, false);
		});
	}

	/**
	 * Approves requests for access to an engine.
	 *
	 * @param request the request, whose session holds the user
	 * @param form    {@code engineId}, {@code requests}, a JSON list of rows with
	 *                {@code requestid}, {@code userid}, {@code type} (the person's
	 *                login type) and {@code permission} (OWNER, EDIT or READ_ONLY),
	 *                and {@code endDate} (optional, for everyone in
	 *                {@code requests}, an ISO date and time with a zone; missing,
	 *                the people with access keep the end date they have and the
	 *                others get access that never ends; blank gives everyone access
	 *                that never ends)
	 * @return 200 when the requests are approved, 400 with the reason when they
	 *         cannot be, and 403 for a user who may not approve them
	 */
	@POST
	@Produces("application/json")
	@Path("approveEngineUserAccessRequest")
	public Response approveEngineUserAccessRequest(@Context HttpServletRequest request,
			MultivaluedMap<String, String> form) {
		String engineId = WebUtility.inputSanitizer(form.getFirst("engineId"));
		String endDate = ResourceUtility.readEndDateOrRemoval(form.getFirst("endDate"));
		return ResourceUtility.respond(request, "approve access requests for engine " + engineId, user -> {
			if (CatalogAdminSettings.adminOnlyForEngine(engineId, Operation.ADD_ACCESS)
					&& !SecurityAdminUtils.userIsAdmin(user)) {
				throw new IllegalAccessException(ADMINS_ONLY);
			}
			// adding user permissions and updating user access requests in bulk
			List<Map<String, String>> requests = new Gson().fromJson(form.getFirst("requests"), List.class);
			AccessPermissionEnum.requireValidLevelNameOnEachRow(requests);
			SecurityEngineUtils.approveEngineUserAccessRequests(user, engineId, requests, endDate);
			Map<String, Object> ret = new HashMap<>();
			ret.put("success", true);
			return ret;
		});
	}

	/**
	 * Denies requests for access to an engine. Only an owner of the engine can, and
	 * the catalog settings can limit it to admins.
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
		String engineId = WebUtility.inputSanitizer(form.getFirst("engineId"));
		return ResourceUtility.respond(request, "deny access requests for engine " + engineId, user -> {
			if (CatalogAdminSettings.adminOnlyForEngine(engineId, Operation.ADD_ACCESS)
					&& !SecurityAdminUtils.userIsAdmin(user)) {
				throw new IllegalAccessException(ADMINS_ONLY);
			}
			// updating user access requests in bulk
			List<String> requestIds = new Gson().fromJson(form.getFirst("requestIds"), List.class);
			requestIds = WebUtility.inputSQLSanitizer(requestIds);
			SecurityEngineUtils.denyEngineUserAccessRequests(user, engineId, requestIds);
			Map<String, Object> ret = new HashMap<>();
			ret.put("success", true);
			return ret;
		});
	}

}
