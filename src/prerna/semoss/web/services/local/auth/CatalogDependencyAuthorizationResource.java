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
import java.util.Objects;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.ToNumberPolicy;

import jakarta.annotation.security.PermitAll;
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
import prerna.auth.User;
import prerna.auth.access.ModelUsageLimit;
import prerna.auth.utils.CatalogAdminSettings;
import prerna.auth.utils.CatalogAdminSettings.Operation;
import prerna.auth.utils.CatalogTypes;
import prerna.auth.utils.SecurityAdminUtils;
import prerna.auth.utils.SecurityCatalogDependencyUtils;
import prerna.auth.utils.SecurityModelUsageLimitUtils;
import prerna.auth.utils.UserCatalogDependencyAccess;
import prerna.semoss.web.services.local.ResourceUtility;
import prerna.util.ValueUtils;
import prerna.web.services.util.WebUtility;

/**
 * The permissions that follow an engine's or a project's dependencies, for any
 * engine or project: whether the signed in user can use everything an item
 * needs, and giving people access to what an item depends on. Which items
 * depend on which is catalog data, which the catalog dependency reactors read
 * and save.
 */
@Path("/auth/catalogDependency")
@PermitAll
public class CatalogDependencyAuthorizationResource {

	private static final String ADMINS_ONLY = "This functionality is limited to only admins";
	/**
	 * The field for a model usage limit, as JSON, empty for no limit defined. A
	 * propagation without it keeps the limit of a person whose access to a model
	 * changes.
	 */
	private static final String USAGE_LIMIT = "usageLimit";
	/** Reads JSON rows, keeping whole numbers whole */
	private static final Gson ROW_GSON = new GsonBuilder().setObjectToNumberStrategy(ToNumberPolicy.LONG_OR_DOUBLE)
			.create();

	/**
	 * Whether the signed in user has everything an engine or a project they can
	 * view needs, as {@link UserCatalogDependencyAccess#check} reads it: each
	 * dependency, all the way down every path the item's calls take, is covered
	 * when the user can use it themselves, or when it gives a delegated permission
	 * to the item that uses it or to the app or agent behind the path. An item that
	 * does not exist and an item the user cannot view get the same answer.
	 *
	 * @param request   the request, whose session holds the user
	 * @param catalogId the engine id or project id
	 * @return {@code ready}, true when nothing is missing; {@code missing}, each
	 *         dependency a path reaches with nothing to cover it; and
	 *         {@code delegated}, each one delegated permissions cover on every
	 *         path, with {@code delegatedTo}, the ids of the apps, agents and
	 *         engines that hold them. Each has its {@code id}, {@code kind},
	 *         {@code type}, {@code isPrivate}, its {@code name} when it is not
	 *         private, {@code dependentId} and {@code role}. 400 without an id, and
	 *         403 for a user who cannot view the item.
	 */
	@GET
	@Produces("application/json")
	@Path("getCatalogDependencyAccess")
	public Response getCatalogDependencyAccess(@Context HttpServletRequest request,
			@QueryParam("catalogId") String catalogId) {
		String sentId = WebUtility.inputSanitizer(catalogId);
		return ResourceUtility.respond(request, "check the access to the dependencies of " + sentId, user -> {
			String id = ValueUtils.requireNonBlank(sentId, "A catalog id is required");
			return UserCatalogDependencyAccess.check(user, id, requireCatalogDependencyViewer(user, id));
		});
	}

	/**
	 * Gives a person access to the engines and projects an engine or project
	 * depends on, or asks their owners for it. The engine or project is
	 * {@code catalogId}. The person's usage limit on the models it depends on is
	 * sent as {@code usageLimit} (JSON, empty for no limit defined). Without it, a
	 * person added to a model gets no limit and a person whose access to a model
	 * changes keeps their limit. Only a model's owners set a limit that differs
	 * from the current one.
	 *
	 * @param request the request, whose session holds the user
	 * @param form    {@code id}, {@code type}, {@code catalogId},
	 *                {@code permission}, {@code endDate} and {@code usageLimit}
	 * @return the engines and projects by what was done for each
	 */
	@POST
	@Produces("application/json")
	@Path("propagateCatalogDependencyPermission")
	public Response propagateCatalogDependencyPermission(@Context HttpServletRequest request,
			MultivaluedMap<String, String> form) {
		String newUserId = WebUtility.inputSQLSanitizer(form.getFirst("id"));
		String newUserType = WebUtility.inputSanitizer(form.getFirst("type"));
		String catalogId = WebUtility.inputSanitizer(form.getFirst("catalogId"));
		String requestedPermission = WebUtility.inputSanitizer(form.getFirst("permission"));
		String endDate = ResourceUtility.readEndDate(form.getFirst("endDate"));

		boolean usageLimitSent = form.containsKey(USAGE_LIMIT);
		String usageLimit = form.getFirst(USAGE_LIMIT);
		return ResourceUtility.respond(request,
				"give user " + newUserId + " access to the dependencies of " + catalogId, user -> {
					requireCatalogDependencyEditor(user, catalogId);
					String level = AccessPermissionEnum.requireValidLevelName(requestedPermission);

					if (usageLimitSent) {
						return SecurityCatalogDependencyUtils.giveAccessToDependencies(user, catalogId, newUserId,
								newUserType, level, endDate, SecurityModelUsageLimitUtils.readJson(usageLimit));
					}
					return SecurityCatalogDependencyUtils.giveAccessToDependencies(user, catalogId, newUserId,
							newUserType, level, endDate);
				});
	}

	/**
	 * Gives people access to the engines and projects an engine or project depends
	 * on, in bulk, as {@link #propagateCatalogDependencyPermission} does for one.
	 * Every row's level is checked before the first row is propagated, so a row
	 * with an unknown level propagates none of them. Each row of
	 * {@code userpermissions} can carry the person's usage limit on the models it
	 * depends on as {@code usageLimit}. Without it, a person whose access to a
	 * model changes keeps their limit.
	 *
	 * @param request the request, whose session holds the user
	 * @param form    {@code catalogId}, {@code endDate} and
	 *                {@code userpermissions}, a JSON list of rows with
	 *                {@code userid}, {@code type}, {@code permission} and
	 *                {@code usageLimit}
	 * @return the engines and projects by what was done for each, under each
	 *         person's id
	 */
	@POST
	@Produces("application/json")
	@Path("propagateCatalogDependencyPermissions")
	public Response propagateCatalogDependencyPermissions(@Context HttpServletRequest request,
			MultivaluedMap<String, String> form) {
		String catalogId = WebUtility.inputSanitizer(form.getFirst("catalogId"));
		String endDate = ResourceUtility.readEndDate(form.getFirst("endDate"));
		return ResourceUtility.respond(request, "give users access to the dependencies of " + catalogId, user -> {
			List<Map<String, Object>> requests = ROW_GSON.fromJson(form.getFirst("userpermissions"), List.class);

			requireCatalogDependencyEditor(user, catalogId);
			AccessPermissionEnum.requireValidLevelNameOnEachRow(requests);

			Map<String, Object> userRet = new HashMap<>();
			for (Map<String, Object> userRequest : requests) {
				String newUserId = Objects.toString(userRequest.get("userid"), null);
				String newUserType = Objects.toString(userRequest.get("type"), null);
				String requestedPermission = Objects.toString(userRequest.get("permission"), null);
				Map<String, Object> responses;
				if (userRequest.containsKey(USAGE_LIMIT)) {
					responses = SecurityCatalogDependencyUtils.giveAccessToDependencies(user, catalogId, newUserId,
							newUserType, requestedPermission, endDate, readUsageLimit(userRequest.get(USAGE_LIMIT)));
				} else {
					responses = SecurityCatalogDependencyUtils.giveAccessToDependencies(user, catalogId, newUserId,
							newUserType, requestedPermission, endDate);
				}
				userRet.put(newUserId, responses);
			}

			Map<String, Object> ret = new HashMap<>();
			ret.put("success", true);
			ret.put("users", userRet);
			return ret;
		});
	}

	/**
	 * Reads a row's {@code usageLimit}, sent as a JSON object or as JSON text.
	 *
	 * @param value the value sent, which may be null
	 * @return the limit, or null for no limit defined
	 * @throws IllegalArgumentException when the value is not a limit
	 */
	private static ModelUsageLimit readUsageLimit(Object value) {
		if (value == null || value instanceof String) {
			return SecurityModelUsageLimitUtils.readJson((String) value);
		}
		// A limit sent as a JSON object was parsed along with its row, so it is
		// written back to JSON text for the reader
		return SecurityModelUsageLimitUtils.readJson(ROW_GSON.toJson(value));
	}

	/**
	 * Reads the type of an engine or project the user can view, refusing a user who
	 * cannot. An item that does not exist and an item they cannot view get the same
	 * answer.
	 *
	 * @param user      the user
	 * @param catalogId the engine id or project id
	 * @return its engine type or project type
	 * @throws IllegalAccessException when they cannot view it
	 */
	private static String requireCatalogDependencyViewer(User user, String catalogId) throws IllegalAccessException {
		try {
			return SecurityCatalogDependencyUtils.resolveCatalogTypeForViewer(user, catalogId);
		} catch (IllegalArgumentException e) {
			// Rethrown so ResourceUtility.respond answers the refusal with 403, not
			// the 400 an IllegalArgumentException gets
			throw new IllegalAccessException(e.getMessage());
		}
	}

	/**
	 * Checks that a user can give people access to what an engine or project
	 * depends on: they can edit it, and they are an admin when only admins can add
	 * people to it. An item that does not exist and an item they cannot edit get
	 * the same answer.
	 *
	 * @param user      the user
	 * @param catalogId the engine id or project id
	 * @throws IllegalAccessException when they cannot
	 */
	private static void requireCatalogDependencyEditor(User user, String catalogId) throws IllegalAccessException {
		String type;
		try {
			type = SecurityCatalogDependencyUtils.resolveCatalogTypeForEditor(user, catalogId);
		} catch (IllegalArgumentException e) {
			// Rethrown so ResourceUtility.respond answers the refusal with 403, not
			// the 400 an IllegalArgumentException gets
			throw new IllegalAccessException(e.getMessage());
		}
		// Projects and engines each have their own admin-only add setting, so the
		// item's type picks the one that applies
		boolean adminOnly = CatalogTypes.isProjectType(type)
				? CatalogAdminSettings.adminOnlyForProject(catalogId, Operation.ADD_ACCESS)
				: CatalogAdminSettings.adminOnlyForEngine(catalogId, Operation.ADD_ACCESS);
		if (adminOnly && !SecurityAdminUtils.userIsAdmin(user)) {
			throw new IllegalAccessException(ADMINS_ONLY);
		}
	}

}
