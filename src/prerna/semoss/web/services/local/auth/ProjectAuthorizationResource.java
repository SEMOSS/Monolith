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
import prerna.auth.utils.SecurityProjectUtils;
import prerna.graph.utility.MsGraphUtility;
import prerna.io.connector.ms.MicrosoftGraphUserLookup;
import prerna.om.Insight;
import prerna.reactor.project.MyProjectsReactor;
import prerna.sablecc2.om.GenRowStruct;
import prerna.sablecc2.om.PixelDataType;
import prerna.sablecc2.om.ReactorKeysEnum;
import prerna.sablecc2.om.nounmeta.NounMetadata;
import prerna.semoss.web.services.local.ResourceUtility;
import prerna.web.services.util.WebUtility;

@Path("/auth/project")
@PermitAll
public class ProjectAuthorizationResource {

	private static final String ADMINS_ONLY = "This functionality is limited to only admins";

	@Context
	protected ServletContext context;

	/**
	 * Get the projects the user has access to
	 * 
	 * @param request
	 * @return
	 */
	@GET
	@Produces("application/json")
	@Path("getProjects")
	public Response getProjectsGET(@Context HttpServletRequest request,
			@QueryParam("projectId") List<String> projectFilter, @QueryParam("filterWord") String searchTerm,
			@QueryParam("limit") Integer limit, @QueryParam("offset") Integer offset,
			@QueryParam("onlyFavorites") Boolean favoritesOnly, @QueryParam("metaKeys") List<String> metaKeys,
			// @QueryParam("metaFilters") Map<String, Object> metaFilters,
			@QueryParam("noMeta") Boolean noMeta, @QueryParam("userT") Boolean includeUserTracking) {
		String term = WebUtility.inputSQLSanitizer(searchTerm);
		List<String> projects = WebUtility.inputSanitizer(projectFilter);
		List<String> keys = WebUtility.inputSanitizer(metaKeys);
		return ResourceUtility.respond(request, "list the projects they can access", user -> {
			// MyProjectsReactor runs directly, not through a pixel: a throwaway
			// insight carries the user, and each filter sent becomes one of its inputs
			MyProjectsReactor reactor = new MyProjectsReactor();
			reactor.In();
			Insight temp = new Insight();
			temp.setUser(user);
			reactor.setInsight(temp);
			if (term != null) {
				GenRowStruct struct = new GenRowStruct();
				struct.add(new NounMetadata(term, PixelDataType.CONST_STRING));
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
			if (projects != null && !projects.isEmpty()) {
				GenRowStruct struct = new GenRowStruct();
				for (String project : projects) {
					struct.add(new NounMetadata(project, PixelDataType.CONST_STRING));
				}
				reactor.getNounStore().addNoun(ReactorKeysEnum.PROJECT.getKey(), struct);
			}
			if (keys != null && !keys.isEmpty()) {
				GenRowStruct struct = new GenRowStruct();
				for (String metaK : keys) {
					struct.add(new NounMetadata(metaK, PixelDataType.CONST_STRING));
				}
				reactor.getNounStore().addNoun(ReactorKeysEnum.META_KEYS.getKey(), struct);
			}
			// if(metaFilters != null) {
			// GenRowStruct struct = new GenRowStruct();
			// struct.add(new NounMetadata(metaFilters, PixelDataType.MAP));
			// reactor.getNounStore().addNoun(ReactorKeysEnum.META_FILTERS.getKey(),
			// struct);
			// }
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

	@POST
	@Produces("application/json")
	@Path("getProjects")
	public Response getProjectsPOST(@Context HttpServletRequest request) {
		return ResourceUtility.respond(request, "list the projects they can access", user -> {
			MyProjectsReactor reactor = new MyProjectsReactor();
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
			if (parameterMap.containsKey("projectId") && parameterMap.get("projectId") != null
					&& parameterMap.get("projectId").length > 0) {
				GenRowStruct struct = new GenRowStruct();
				String[] projectFilter = parameterMap.get("projectId");
				for (String project : projectFilter) {
					struct.add(new NounMetadata(project, PixelDataType.CONST_STRING));
				}
				reactor.getNounStore().addNoun(ReactorKeysEnum.PROJECT.getKey(), struct);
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
	 * Get the user app permission level
	 * 
	 * @param request
	 * @param form
	 * @return
	 */
	@GET
	@Produces("application/json")
	@Path("getUserProjectPermission")
	public Response getUserProjectPermission(@Context HttpServletRequest request,
			@QueryParam("projectId") String projectId, @QueryParam("searchTerm") String searchTerm) {
		String project = WebUtility.inputSanitizer(projectId);
		String action = "read their permission on project " + project;
		return ResourceUtility.respond(request, action, user -> {
			AccessPermissionEnum level = SecurityProjectUtils.getCurrentUserProjectLevel(user, project);
			String permission = level == null ? null : level.getLevelName();
			if (permission == null) {
				// are you discoverable?
				if (SecurityProjectUtils.projectIsDiscoverable(project)) {
					permission = "DISCOVERABLE";
				} else {
					throw new IllegalAccessException("User does not have access to this project");
				}
			}

			Map<String, String> ret = new HashMap<>();
			ret.put("permission", permission);
			return ret;
		});
	}

	/**
	 * Get the project users and their permissions
	 * 
	 * @param request
	 * @param form
	 * @return
	 */
	@GET
	@Produces("application/json")
	@Path("getProjectUsers")
	public Response getProjectUsers(@Context HttpServletRequest request, @QueryParam("projectId") String projectId,
			@QueryParam("userId") String userId, @QueryParam("searchTerm") String searchTerm,
			@QueryParam("permission") String permission, @QueryParam("limit") long limit,
			@QueryParam("offset") long offset) {
		String project = WebUtility.inputSanitizer(projectId);
		String member = WebUtility.inputSQLSanitizer(userId);
		String term = WebUtility.inputSQLSanitizer(searchTerm);
		String level = WebUtility.inputSanitizer(permission);
		// One search serves both: the search term wins over userId, and either one
		// matches a user's id, name, username or email
		String searchParam = term != null ? term : member;
		return ResourceUtility.respond(request, "list the users of project " + project, user -> {
			List<Map<String, Object>> members = SecurityProjectUtils.getProjectUsers(user, project, searchParam, level,
					limit, offset);
			long totalMembers = SecurityProjectUtils.getProjectUsersCount(user, project, searchParam, level);
			Map<String, Object> ret = new HashMap<>();
			ret.put("totalMembers", totalMembers);
			ret.put("members", members);
			return ret;
		});
	}

	/**
	 * Gives a person access to a project.
	 *
	 * @param request the request, whose session holds the user
	 * @param form    {@code projectId}, {@code id} (the person), {@code type}
	 *                (their login type; with none, the id's sole login is used),
	 *                {@code permission} (OWNER, EDIT or READ_ONLY) and
	 *                {@code endDate} (optional, an ISO date and time with a zone;
	 *                missing or blank, the access never ends)
	 * @return 200 when the access is given, 400 with the reason when it cannot be,
	 *         and 403 for a user who may not give it
	 */
	@POST
	@Produces("application/json")
	@Path("addProjectUserPermission")
	public Response addProjectUserPermission(@Context HttpServletRequest request, MultivaluedMap<String, String> form) {
		String newUserId = WebUtility.inputSQLSanitizer(form.getFirst("id"));
		String newUserType = ResourceUtility.readLoginType(form.getFirst("type"));
		String projectId = WebUtility.inputSanitizer(form.getFirst("projectId"));
		String permission = WebUtility.inputSanitizer(form.getFirst("permission"));
		String endDate = ResourceUtility.readEndDate(form.getFirst("endDate"));
		return ResourceUtility.respond(request, "add user " + newUserId + " to project " + projectId, user -> {
			// SecurityProjectUtils leaves the admin-only add setting to its
			// endpoints, so it is checked here, by the project's type; the user's own
			// level on the project is checked when the change is saved
			if (CatalogAdminSettings.adminOnlyForProject(projectId, Operation.ADD_ACCESS)
					&& !SecurityAdminUtils.userIsAdmin(user)) {
				throw new IllegalAccessException(ADMINS_ONLY);
			}
			String level = AccessPermissionEnum.requireValidLevelName(permission);
			SecurityProjectUtils.addProjectUser(user, newUserId, newUserType, projectId, level, endDate);
			Map<String, Object> ret = new HashMap<>();
			ret.put("success", true);
			return ret;
		});
	}

	/**
	 * Changes a person's access to a project.
	 *
	 * @param request the request, whose session holds the user
	 * @param form    {@code projectId}, {@code id} (the person), {@code type}
	 *                (their login type; with none, the id's sole login is used),
	 *                {@code permission} (optional, OWNER, EDIT or READ_ONLY;
	 *                missing or blank keeps the level the person has) and
	 *                {@code endDate} (optional, an ISO date and time with a zone;
	 *                missing keeps the end date the person has, and blank removes
	 *                it, so the access never ends)
	 * @return 200 when the access is changed, 400 with the reason when it cannot
	 *         be, and 403 when the user may not change it or the person has no
	 *         access
	 */
	@POST
	@Produces("application/json")
	@Path("editProjectUserPermission")
	public Response editProjectUserPermission(@Context HttpServletRequest request,
			MultivaluedMap<String, String> form) {
		String existingUserId = WebUtility.inputSQLSanitizer(form.getFirst("id"));
		String existingUserType = ResourceUtility.readLoginType(form.getFirst("type"));
		String projectId = WebUtility.inputSanitizer(form.getFirst("projectId"));
		String newPermission = WebUtility.inputSanitizer(form.getFirst("permission"));
		String endDate = ResourceUtility.readEndDateOrRemoval(form.getFirst("endDate"));
		return ResourceUtility.respond(request, "edit user " + existingUserId + " on project " + projectId, user -> {
			if (CatalogAdminSettings.adminOnlyForProject(projectId, Operation.ADD_ACCESS)
					&& !SecurityAdminUtils.userIsAdmin(user)) {
				throw new IllegalAccessException(ADMINS_ONLY);
			}
			SecurityProjectUtils.editProjectUserPermission(user, existingUserId, existingUserType, projectId,
					AccessPermissionEnum.requireValidLevelNameIfPresent(newPermission), endDate);
			Map<String, Object> ret = new HashMap<>();
			ret.put("success", true);
			return ret;
		});
	}

	/**
	 * Changes many people's access to a project.
	 *
	 * @param request the request, whose session holds the user
	 * @param form    {@code projectId}, {@code userpermissions}, a JSON list of
	 *                rows with {@code userid}, {@code type} (the person's login
	 *                type) and {@code permission} (optional, OWNER, EDIT or
	 *                READ_ONLY; a row without it keeps the person's level), and
	 *                {@code endDate} (optional, for everyone in
	 *                {@code userpermissions}, an ISO date and time with a zone;
	 *                missing keeps the end date each person has, and blank removes
	 *                it, so the access never ends)
	 * @return 200 when the access is changed, 400 with the reason when it cannot
	 *         be, and 403 for a user who may not change access to the project
	 */
	@POST
	@Produces("application/json")
	@Path("editProjectUserPermissions")
	public Response editProjectUserPermissions(@Context HttpServletRequest request,
			MultivaluedMap<String, String> form) {
		String projectId = WebUtility.inputSanitizer(form.getFirst("projectId"));
		String endDate = ResourceUtility.readEndDateOrRemoval(form.getFirst("endDate"));
		return ResourceUtility.respond(request, "edit user permissions on project " + projectId, user -> {
			if (CatalogAdminSettings.adminOnlyForProject(projectId, Operation.ADD_ACCESS)
					&& !SecurityAdminUtils.userIsAdmin(user)) {
				throw new IllegalAccessException(ADMINS_ONLY);
			}
			List<Map<String, String>> requests = new Gson().fromJson(form.getFirst("userpermissions"), List.class);
			AccessPermissionEnum.requireValidLevelNameOnEachRowIfPresent(requests);
			SecurityProjectUtils.editProjectUserPermissions(user, projectId, requests, endDate);
			Map<String, Object> ret = new HashMap<>();
			ret.put("success", true);
			return ret;
		});
	}

	/**
	 * Remove user permission for an app
	 * 
	 * The person is {@code id}, with their login type as {@code type}; with no
	 * type, the id's sole login is used.
	 *
	 * @param request
	 * @param form
	 * @return
	 */
	@POST
	@Produces("application/json")
	@Path("removeProjectUserPermission")
	public Response removeProjectUserPermission(@Context HttpServletRequest request,
			MultivaluedMap<String, String> form) {
		String existingUserId = WebUtility.inputSQLSanitizer(form.getFirst("id"));
		String existingUserType = ResourceUtility.readLoginType(form.getFirst("type"));
		String projectId = WebUtility.inputSanitizer(form.getFirst("projectId"));
		String action = "remove user " + existingUserId + " from project " + projectId;
		return ResourceUtility.respond(request, action, user -> {
			if (CatalogAdminSettings.adminOnlyForProject(projectId, Operation.ADD_ACCESS)
					&& !SecurityAdminUtils.userIsAdmin(user)) {
				throw new IllegalAccessException(ADMINS_ONLY);
			}
			SecurityProjectUtils.removeProjectUser(user, existingUserId, existingUserType, projectId);
			Map<String, Object> ret = new HashMap<>();
			ret.put("success", true);
			return ret;
		});
	}

	/**
	 * Set whether a project can be cloned as a template by users who can view it.
	 *
	 * @param request current request
	 * @param form    projectId and template boolean
	 * @return operation status
	 */
	@POST
	@Produces("application/json")
	@Path("setProjectTemplate")
	public Response setProjectTemplate(@Context HttpServletRequest request, MultivaluedMap<String, String> form) {
		String projectIdInput = form.getFirst("projectId");
		String templateInput = form.getFirst("template");
		String projectId = WebUtility.inputSanitizer(projectIdInput);
		boolean isTemplate = Boolean.parseBoolean(templateInput);
		return ResourceUtility.respond(request, "set whether project " + projectId + " is a template", user -> {
			// The raw value is checked, since parseBoolean reads anything that is
			// not true, a typo included, as false
			if (projectIdInput == null || projectIdInput.trim().isEmpty() || templateInput == null
					|| !("true".equalsIgnoreCase(templateInput) || "false".equalsIgnoreCase(templateInput))) {
				throw new IllegalArgumentException("projectId and a true or false template value are required");
			}
			SecurityProjectUtils.setProjectTemplate(user, projectId, isTemplate);
			Map<String, Object> ret = new HashMap<>();
			ret.put("success", true);
			return ret;
		});
	}

	/**
	 * Sets whether a project has a login page of its own in its portal, so its
	 * portal is served to signed out visitors for them to sign in there. Only the
	 * project's owners can change it.
	 *
	 * @param request the request
	 * @param form    projectId, and customLogin as true or false
	 * @return whether the flag was saved
	 */
	@POST
	@Produces("application/json")
	@Path("setProjectCustomLogin")
	public Response setProjectCustomLogin(@Context HttpServletRequest request, MultivaluedMap<String, String> form) {
		String projectIdInput = form.getFirst("projectId");
		String customLoginInput = form.getFirst("customLogin");
		String projectId = WebUtility.inputSanitizer(projectIdInput);
		boolean hasCustomLogin = Boolean.parseBoolean(customLoginInput);
		return ResourceUtility.respond(request, "set whether project " + projectId + " has its own login page",
				user -> {
					if (projectIdInput == null || projectIdInput.trim().isEmpty()
							|| !("true".equalsIgnoreCase(customLoginInput)
									|| "false".equalsIgnoreCase(customLoginInput))) {
						throw new IllegalArgumentException(
								"projectId and a true or false customLogin value are required");
					}
					SecurityProjectUtils.setProjectCustomLogin(user, projectId, hasCustomLogin);
					Map<String, Object> ret = new HashMap<>();
					ret.put("success", true);
					return ret;
				});
	}

	/**
	 * Get the app as being global (read only) for the entire semoss instance
	 * 
	 * @param request
	 * @param form
	 * @return
	 */
	@POST
	@Produces("application/json")
	@Path("setProjectGlobal")
	public Response setProjectGlobal(@Context HttpServletRequest request, MultivaluedMap<String, String> form) {
		String projectId = WebUtility.inputSanitizer(form.getFirst("projectId"));
		boolean isPublic = Boolean.parseBoolean(form.getFirst("public"));
		String action = "make project " + projectId + (isPublic ? " public" : " private");
		return ResourceUtility.respond(request, action, user -> {
			if (CatalogAdminSettings.adminOnlyForProject(projectId, Operation.SET_PUBLIC)
					&& !SecurityAdminUtils.userIsAdmin(user)) {
				throw new IllegalAccessException(ADMINS_ONLY);
			}
			SecurityProjectUtils.setProjectGlobal(user, projectId, isPublic);
			Map<String, Object> ret = new HashMap<>();
			ret.put("success", true);
			return ret;
		});
	}

	/**
	 * Set the project as being discoverable for the entire semoss instance
	 * 
	 * @param request
	 * @param form
	 * @return
	 */
	@POST
	@Produces("application/json")
	@Path("setProjectDiscoverable")
	public Response setProjectDiscoverable(@Context HttpServletRequest request, MultivaluedMap<String, String> form) {
		String projectId = WebUtility.inputSanitizer(form.getFirst("projectId"));
		boolean isDiscoverable = Boolean.parseBoolean(form.getFirst("discoverable"));
		String action = "make project " + projectId + (isDiscoverable ? " discoverable" : " not discoverable");
		return ResourceUtility.respond(request, action, user -> {
			if (CatalogAdminSettings.adminOnlyForProject(projectId, Operation.SET_DISCOVERABLE)
					&& !SecurityAdminUtils.userIsAdmin(user)) {
				throw new IllegalAccessException(ADMINS_ONLY);
			}
			SecurityProjectUtils.setProjectDiscoverable(user, projectId, isDiscoverable);
			Map<String, Object> ret = new HashMap<>();
			ret.put("success", true);
			return ret;
		});
	}

	/**
	 * Set the app visibility for the user to be seen
	 * 
	 * @param request
	 * @param form
	 * @return
	 */
	@POST
	@Produces("application/json")
	@Path("setProjectVisibility")
	public Response setProjectVisibility(@Context HttpServletRequest request, MultivaluedMap<String, String> form) {
		String projectId = WebUtility.inputSanitizer(form.getFirst("projectId"));
		boolean visible = Boolean.parseBoolean(form.getFirst("visibility"));
		String action = (visible ? "show" : "hide") + " project " + projectId;
		return ResourceUtility.respond(request, action, user -> {
			SecurityProjectUtils.setProjectVisibility(user, projectId, visible);
			return true;
		});
	}

	/**
	 * Set the app as favorited by the user
	 * 
	 * @param request
	 * @param form
	 * @return
	 */
	@POST
	@Produces("application/json")
	@Path("setProjectFavorite")
	public Response setProjectFavorite(@Context HttpServletRequest request, MultivaluedMap<String, String> form) {
		String projectId = WebUtility.inputSanitizer(form.getFirst("projectId"));
		boolean isFavorite = Boolean.parseBoolean(form.getFirst("isFavorite"));
		String action = (isFavorite ? "favorite" : "unfavorite") + " project " + projectId;
		return ResourceUtility.respond(request, action, user -> {
			SecurityProjectUtils.setProjectFavorite(user, projectId, isFavorite);
			return true;
		});
	}

	/**
	 * Get users with no access to a given app
	 * 
	 * @param request
	 * @param form
	 * @return
	 */
	@GET
	@Produces("application/json")
	@Path("getProjectUsersNoCredentials")
	public Response getProjectUsersNoCredentials(@Context HttpServletRequest request,
			@QueryParam("projectId") String projectId, @QueryParam("searchTerm") String searchTerm,
			@QueryParam("limit") long limit, @QueryParam("offset") long offset,
			@QueryParam(MicrosoftGraphUserLookup.LOOKUP_PARAM) String msGraphLookup) {
		String project = WebUtility.inputSanitizer(projectId);
		String term = WebUtility.inputSQLSanitizer(searchTerm);
		return ResourceUtility.respond(request, "find people to add to project " + project, user -> {
			// when the directory is not used
			// then we will look at our security db
			if (!MicrosoftGraphUserLookup.useDirectory(msGraphLookup)) {
				return SecurityProjectUtils.getProjectUsersNoCredentials(user, project, term, limit, offset);
			}
			return MsGraphUtility.getProjectUsers(request, user, project, term, limit, offset, false);
		});
	}

	/**
	 * Approves requests for access to a project.
	 *
	 * @param request the request, whose session holds the user
	 * @param form    {@code projectId}, {@code requests}, a JSON list of rows with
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
	@Path("approveProjectUserAccessRequest")
	public Response approveProjectUserAccessRequest(@Context HttpServletRequest request,
			MultivaluedMap<String, String> form) {
		String projectId = WebUtility.inputSanitizer(form.getFirst("projectId"));
		String endDate = ResourceUtility.readEndDateOrRemoval(form.getFirst("endDate"));
		return ResourceUtility.respond(request, "approve access requests for project " + projectId, user -> {
			if (CatalogAdminSettings.adminOnlyForProject(projectId, Operation.ADD_ACCESS)
					&& !SecurityAdminUtils.userIsAdmin(user)) {
				throw new IllegalAccessException(ADMINS_ONLY);
			}
			// adding user permissions and updating user access requests in bulk
			List<Map<String, String>> requests = new Gson().fromJson(form.getFirst("requests"), List.class);
			AccessPermissionEnum.requireValidLevelNameOnEachRow(requests);
			SecurityProjectUtils.approveProjectUserAccessRequests(user, projectId, requests, endDate);
			Map<String, Object> ret = new HashMap<>();
			ret.put("success", true);
			return ret;
		});
	}

	/**
	 * deny of user access requests
	 * 
	 * @param request
	 * @param form
	 * @return
	 */
	@POST
	@Produces("application/json")
	@Path("denyProjectUserAccessRequest")
	public Response denyProjectUserAccessRequest(@Context HttpServletRequest request,
			MultivaluedMap<String, String> form) {
		String projectId = WebUtility.inputSanitizer(form.getFirst("projectId"));
		return ResourceUtility.respond(request, "deny access requests for project " + projectId, user -> {
			if (CatalogAdminSettings.adminOnlyForProject(projectId, Operation.ADD_ACCESS)
					&& !SecurityAdminUtils.userIsAdmin(user)) {
				throw new IllegalAccessException(ADMINS_ONLY);
			}
			// updating user access requests in bulk
			List<String> requestids = new Gson().fromJson(form.getFirst("requestids"), List.class);
			requestids = WebUtility.inputSQLSanitizer(requestids);
			SecurityProjectUtils.denyProjectUserAccessRequests(user, projectId, requestids);
			Map<String, Object> ret = new HashMap<>();
			ret.put("success", true);
			return ret;
		});
	}

	/**
	 * Gives many people access to a project.
	 *
	 * @param request the request, whose session holds the user
	 * @param form    {@code projectId}, {@code userpermissions}, a JSON list of
	 *                rows with {@code userid}, {@code type} (the person's login
	 *                type) and {@code permission} (OWNER, EDIT or READ_ONLY), and
	 *                {@code endDate} (optional, for everyone in
	 *                {@code userpermissions}, an ISO date and time with a zone;
	 *                missing or blank, the access never ends)
	 * @return 200 when the access is given, 400 with the reason when it cannot be,
	 *         and 403 for a user who may not give access to the project
	 */
	@POST
	@Produces("application/json")
	@Path("addProjectUserPermissions")
	public Response addProjectUserPermissions(@Context HttpServletRequest request,
			MultivaluedMap<String, String> form) {
		String projectId = WebUtility.inputSanitizer(form.getFirst("projectId"));
		String endDate = ResourceUtility.readEndDate(form.getFirst("endDate"));
		return ResourceUtility.respond(request, "add users to project " + projectId, user -> {
			if (CatalogAdminSettings.adminOnlyForProject(projectId, Operation.ADD_ACCESS)
					&& !SecurityAdminUtils.userIsAdmin(user)) {
				throw new IllegalAccessException(ADMINS_ONLY);
			}
			// adding user permissions in bulk
			List<Map<String, String>> permission = AccessPermissionEnum
					.requireValidLevelNameOnEachRow(new Gson().fromJson(form.getFirst("userpermissions"), List.class));
			// users picked from the Microsoft directory may not be in the security db yet
			if (MicrosoftGraphUserLookup.isEnabled()) {
				MicrosoftGraphUserLookup.addMissingUsers(user, permission);
			}

			SecurityProjectUtils.addProjectUserPermissions(user, projectId, permission, endDate);
			Map<String, Object> ret = new HashMap<>();
			ret.put("success", true);
			return ret;
		});
	}

	/**
	 * Remove user permissions for an project, in bulk
	 * 
	 * {@code ids} lists the people, each a user id or an object with an {@code id}
	 * and a {@code type}, their login type; with no type, the id's sole login is
	 * used.
	 *
	 * @param request
	 * @param form
	 * @return
	 */
	@POST
	@Produces("application/json")
	@Path("removeProjectUserPermissions")
	public Response removeProjectUserPermissions(@Context HttpServletRequest request,
			MultivaluedMap<String, String> form) {
		String projectId = WebUtility.inputSanitizer(form.getFirst("projectId"));
		return ResourceUtility.respond(request, "remove users from project " + projectId, user -> {
			List<Pair<String, String>> logins = ResourceUtility.readLogins(form.getFirst("ids"));
			if (CatalogAdminSettings.adminOnlyForProject(projectId, Operation.ADD_ACCESS)
					&& !SecurityAdminUtils.userIsAdmin(user)) {
				throw new IllegalAccessException(ADMINS_ONLY);
			}
			SecurityProjectUtils.removeProjectUsers(user, logins, projectId);
			Map<String, Object> ret = new HashMap<>();
			ret.put("success", true);
			return ret;
		});
	}

	/**
	 * Lists the apps, agents and engines a project gives a permission to. An app's
	 * custom reactors, an agent's runs, or an engine's own code, use the permission
	 * in place of the signed in user's own. The project's editors and owners list
	 * them.
	 *
	 * @param request   the request, whose session holds the user
	 * @param projectId the project
	 * @return one entry for each app and engine, with its id, catalog type
	 *         ({@code PROJECT} for an app or an agent), name and subtype, and its
	 *         level and end date; 403 for a user who cannot edit the project
	 */
	@GET
	@Produces("application/json")
	@Path("getProjectGranteePermissions")
	public Response getProjectGranteePermissions(@Context HttpServletRequest request,
			@QueryParam("projectId") String projectId) {
		String id = WebUtility.inputSanitizer(projectId);
		return ResourceUtility.respond(request, "list the apps and engines project " + id + " gives a permission to",
				user -> SecurityProjectUtils.getProjectGranteePermissions(user, id));
	}

	/**
	 * Gives an app or an agent a permission on a project, or changes the one it
	 * has, so an app's custom reactors or an agent's runs can use the project for
	 * people who have no access to it. A project gives access to apps and agents
	 * only. Only the project's owners can.
	 *
	 * @param request the request, whose session holds the user
	 * @param form    {@code projectId}, {@code granteeEngineId},
	 *                {@code granteeEngineType} ({@code PROJECT}),
	 *                {@code permission} (READ_ONLY or EDIT; missing or blank keeps
	 *                the level the grantee has, and is refused when it has none)
	 *                and {@code endDate} (optional, an ISO date and time with a
	 *                zone; missing keeps the end date the grantee has, and blank
	 *                removes it, so the access never ends)
	 * @return 200 when the permission is saved, 400 with the reason when it cannot
	 *         be, and 403 for a user who is not an owner of the project
	 */
	@POST
	@Produces("application/json")
	@Path("setProjectGranteePermission")
	public Response setProjectGranteePermission(@Context HttpServletRequest request,
			MultivaluedMap<String, String> form) {
		String projectId = WebUtility.inputSanitizer(form.getFirst("projectId"));
		String granteeEngineId = WebUtility.inputSanitizer(form.getFirst("granteeEngineId"));
		String granteeEngineType = WebUtility.inputSanitizer(form.getFirst("granteeEngineType"));
		String permission = WebUtility.inputSanitizer(form.getFirst("permission"));
		String endDate = ResourceUtility.readEndDateOrRemoval(form.getFirst("endDate"));
		String action = "set the access of " + granteeEngineType + " " + granteeEngineId + " to project " + projectId;
		return ResourceUtility.respond(request, action, user -> {
			// The owner check and the admin-only add setting are both applied when
			// SecurityProjectUtils saves the change
			String level = AccessPermissionEnum.requireValidLevelNameIfPresent(permission);
			SecurityProjectUtils.setProjectGranteePermission(user, granteeEngineId, granteeEngineType, projectId, level,
					endDate);
			Map<String, Object> ret = new HashMap<>();
			ret.put("success", true);
			return ret;
		});
	}

	/**
	 * Takes away the permission a project gives an app, an agent or an engine. Only
	 * the project's owners can.
	 *
	 * @param request the request, whose session holds the user
	 * @param form    {@code projectId}, {@code granteeEngineId} and
	 *                {@code granteeEngineType}
	 * @return 200 when the permission is taken away, 400 with the reason when it
	 *         cannot be, and 403 for a user who is not an owner of the project
	 */
	@POST
	@Produces("application/json")
	@Path("removeProjectGranteePermission")
	public Response removeProjectGranteePermission(@Context HttpServletRequest request,
			MultivaluedMap<String, String> form) {
		String projectId = WebUtility.inputSanitizer(form.getFirst("projectId"));
		String granteeEngineId = WebUtility.inputSanitizer(form.getFirst("granteeEngineId"));
		String granteeEngineType = WebUtility.inputSanitizer(form.getFirst("granteeEngineType"));
		String action = "take away the access of " + granteeEngineType + " " + granteeEngineId + " to project "
				+ projectId;
		return ResourceUtility.respond(request, action, user -> {
			SecurityProjectUtils.removeProjectGranteePermission(user, granteeEngineId, granteeEngineType, projectId);
			Map<String, Object> ret = new HashMap<>();
			ret.put("success", true);
			return ret;
		});
	}

}
