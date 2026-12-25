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
import prerna.auth.AccessToken;
import prerna.auth.utils.SecurityAdminUtils;
import prerna.auth.utils.SecurityProjectUtils;
import prerna.auth.utils.reactors.admin.AdminMyProjectsReactor;
import prerna.engine.impl.SmssEditCopy;
import prerna.graph.utility.MsGraphUtility;
import prerna.io.connector.ms.MicrosoftGraphUserLookup;
import prerna.om.Insight;
import prerna.sablecc2.om.GenRowStruct;
import prerna.sablecc2.om.PixelDataType;
import prerna.sablecc2.om.ReactorKeysEnum;
import prerna.sablecc2.om.nounmeta.NounMetadata;
import prerna.semoss.web.services.local.ProjectResource;
import prerna.semoss.web.services.local.ResourceUtility;
import prerna.web.services.util.WebUtility;

@Path("/auth/admin/project")
@PermitAll
public class AdminProjectAuthorizationResource {

	@Context
	protected ServletContext context;

	/**
	 * Lists every project on the server for an admin, sorted by name.
	 *
	 * @param request              the request, whose session holds the signed in
	 *                             user
	 * @param projectFilter        keep only these project ids; null or empty for
	 *                             every project
	 * @param searchTerm           keep only the projects whose id, name, or display
	 *                             name matches; null or blank for no search
	 * @param limit                the most projects to return, or null for no limit
	 * @param offset               how many projects to skip, or null for none
	 * @param metaKeys             the metadata keys to add to each project; null or
	 *                             empty for all of them, and markdown is never
	 *                             added
	 * @param noMeta               true to leave the metadata out
	 * @param includeUserTracking  has no effect; projects are listed the same with
	 *                             or without it
	 * @param permissionUser       the user id whose level on each project is added
	 *                             and checked by {@code effectivePermissions}; null
	 *                             or blank for none
	 * @param permissionUserType   the login type of {@code permissionUser}, such as
	 *                             {@code NATIVE}; required with it
	 * @param effectivePermissions keep only the projects on which permissionUser
	 *                             has one of these level ids now; null or empty for
	 *                             no filter
	 * @param createdBy            keep only the projects made by one of these
	 *                             people, as a JSON list of objects with an
	 *                             {@code id} and a login {@code type}; null or
	 *                             blank for no filter
	 * @param createdByMe          true to keep the projects the admin made, along
	 *                             with those of {@code createdBy}
	 * @return the response: one map per project, with its details and metadata
	 */
	@GET
	@Produces("application/json")
	@Path("getProjects")
	public Response getProjectsGET(@Context HttpServletRequest request,
			@QueryParam("projectId") List<String> projectFilter, @QueryParam("filterWord") String searchTerm,
			@QueryParam("limit") Integer limit, @QueryParam("offset") Integer offset,
			@QueryParam("metaKeys") List<String> metaKeys,
//			@QueryParam("metaFilters") Map<String, Object> metaFilters,
			@QueryParam("noMeta") Boolean noMeta, @QueryParam("userT") Boolean includeUserTracking,
			@QueryParam("permissionUser") String permissionUser,
			@QueryParam("permissionUserType") String permissionUserType,
			@QueryParam("effectivePermissions") List<Integer> effectivePermissions,
			@QueryParam("createdBy") String createdBy, @QueryParam("createdByMe") Boolean createdByMe) {
		String term = WebUtility.inputSQLSanitizer(searchTerm);
		List<String> projects = WebUtility.inputSQLSanitizer(projectFilter);
		List<String> keys = WebUtility.inputSQLSanitizer(metaKeys);
		return ResourceUtility.respondAsAdmin(request, "list all projects", user -> {
			AdminMyProjectsReactor reactor = new AdminMyProjectsReactor();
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
			if (projects != null && !projects.isEmpty()) {
				GenRowStruct struct = new GenRowStruct();
				for (String engine : projects) {
					struct.add(new NounMetadata(engine, PixelDataType.CONST_STRING));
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

			NounMetadata outputNoun = reactor.execute();
			return outputNoun.getValue();
		});
	}

	/**
	 * Lists every project on the server for an admin, sorted by name, with the
	 * filters sent as a form. It takes a filter on metadata, {@code metaFilters},
	 * as a JSON object of metadata keys and values.
	 *
	 * @param request the request, whose session holds the signed in user and whose
	 *                form holds the filters: filterWord, limit, offset, projectId,
	 *                metaKeys, metaFilters, noMeta, userT, permissionUser and the
	 *                permissionUserType required with it, effectivePermissions,
	 *                createdBy and createdByMe
	 * @return the response: one map per project, with its details and metadata
	 */
	@POST
	@Produces("application/json")
	@Path("getProjects")
	public Response getProjectsPOST(@Context HttpServletRequest request) {
		return ResourceUtility.respondAsAdmin(request, "list all projects", user -> {
			AdminMyProjectsReactor reactor = new AdminMyProjectsReactor();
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
				struct.add(
						new NounMetadata(parameterMap.get("permissionUserType")[0].trim(), PixelDataType.CONST_STRING));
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

			NounMetadata outputNoun = reactor.execute();
			return outputNoun.getValue();
		});
	}

	/**
	 * Lists the projects a person has a grant on, with the level of each, for an
	 * admin.
	 *
	 * The person is {@code userId}, with their login type as {@code userType}; with
	 * no type, the grants of every login of the id are read.
	 *
	 * @param request      the request, whose session holds the signed in user
	 * @param userId       the person's user id
	 * @param userType     the person's login type, such as {@code NATIVE}; null or
	 *                     blank for every login of the id
	 * @param projectTypes keep only the projects of these types; null or empty for
	 *                     every type
	 * @param searchTerm   keep only the projects whose id, name, or display name
	 *                     matches; null or blank for no search
	 * @param limit        the most projects to return, or 0 or less for all
	 * @param offset       the projects to skip, or 0 or less for none
	 * @return the response: a row for each grant, with the project and the level
	 */
	@GET
	@Path("/getAllUserProjects")
	@Produces("application/json")
	public Response getAllUserProjects(@Context HttpServletRequest request, @QueryParam("userId") String userId,
			@QueryParam("userType") String userType, @QueryParam("projectTypes") List<String> projectTypes,
			@QueryParam("searchTerm") String searchTerm, @QueryParam("limit") long limit,
			@QueryParam("offset") long offset) {
		String id = WebUtility.inputSQLSanitizer(userId);
		String loginType = ResourceUtility.readLoginType(userType);
		String term = WebUtility.inputSQLSanitizer(searchTerm);
		List<String> types = WebUtility.inputSanitizer(projectTypes);
		return ResourceUtility.respondAsAdmin(request, "list the projects of user " + id,
				SecurityAdminUtils::getInstance,
				(user, adminUtils) -> adminUtils.getAllUserProjects(id, loginType, types, term, limit, offset));
	}

	/**
	 * Lists the projects a person has no grant on, for an admin to give them
	 * access.
	 *
	 * The person is {@code userId}, with their login type as {@code userType}; with
	 * no type, the grants of every login of the id are read.
	 *
	 * @param request      the request, whose session holds the signed in user
	 * @param userId       the person's user id
	 * @param userType     the person's login type, such as {@code NATIVE}; null or
	 *                     blank for every login of the id
	 * @param projectTypes keep only the projects of these types; null or empty for
	 *                     every type
	 * @param searchTerm   keep only the projects whose id, name, or display name
	 *                     matches; null or blank for no search
	 * @param limit        the most projects to return, or 0 or less for all
	 * @param offset       the projects to skip, or 0 or less for none
	 * @return the response: a row for each project the person has no access to,
	 *         with its id, names and type
	 */
	@GET
	@Path("/getUserProjectsNoCredentials")
	@Produces("application/json")
	public Response getUserProjectsNoCredentials(@Context HttpServletRequest request,
			@QueryParam("userId") String userId, @QueryParam("userType") String userType,
			@QueryParam("projectTypes") List<String> projectTypes, @QueryParam("searchTerm") String searchTerm,
			@QueryParam("limit") long limit, @QueryParam("offset") long offset) {
		String id = WebUtility.inputSQLSanitizer(userId);
		String loginType = ResourceUtility.readLoginType(userType);
		String term = WebUtility.inputSQLSanitizer(searchTerm);
		List<String> types = WebUtility.inputSanitizer(projectTypes);
		return ResourceUtility.respondAsAdmin(request, "list the projects user " + id + " does not have access to",
				SecurityAdminUtils::getInstance, (user, adminUtils) -> adminUtils.getUserProjectsNoCredentials(id,
						loginType, types, term, limit, offset));
	}

	/**
	 * Saves new smss content for any project, in admin mode, and opens the project
	 * again with it. A changed {@code PROJECT_DISPLAY_NAME} is saved to the
	 * security database in admin mode too. The owner's endpoint is
	 * {@code /project-<projectId>/updateSmssFile}.
	 *
	 * @param request the request, whose session holds the admin
	 * @param form    {@code projectId}, {@code smss}, the new content of the file,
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
		String requestedId = WebUtility.inputSanitizer(form.getFirst("projectId"));
		String projectId = WebUtility.safePathSegment(requestedId);
		String smss = form.getFirst("smss");
		String smssHash = form.getFirst(SmssEditCopy.SMSS_HASH);
		return ResourceUtility.respondAsAdmin(request, "update the smss of project " + requestedId,
				SecurityAdminUtils::getInstance, (user, adminUtils) -> {
					if (projectId == null || !SecurityProjectUtils.projectExists(projectId)) {
						throw new IllegalArgumentException("Project " + requestedId + " does not exist");
					}
					return ProjectResource.saveSmssFile(user, adminUtils, projectId, smss, smssHash);
				});
	}

	/**
	 * Gives a person one level on every project, for an admin.
	 *
	 * @param request the request, whose session holds the admin
	 * @param form    {@code userId} (the person), {@code userType} (their login
	 *                type; with none, the id's sole login is used),
	 *                {@code permission} (OWNER, EDIT or READ_ONLY), {@code endDate}
	 *                (optional, an ISO date and time with a zone; missing or blank,
	 *                the projects the person has access to keep their end date and
	 *                the others are given with no end date) and {@code isAddNew}
	 *                (true adds the projects the person has no access to, and
	 *                anything else changes the ones they have access to)
	 * @return 200 when the access is given, 400 with the reason when it cannot be,
	 *         and 403 for a user who is not an admin
	 */
	@POST
	@Path("/grantAllProjects")
	@Produces("application/json")
	public Response grantAllProjects(@Context HttpServletRequest request, MultivaluedMap<String, String> form) {
		String userId = WebUtility.inputSQLSanitizer(form.getFirst("userId"));
		String userType = ResourceUtility.readLoginType(form.getFirst("userType"));
		String permission = WebUtility.inputSQLSanitizer(form.getFirst("permission"));
		boolean isAddNew = Boolean.parseBoolean(form.getFirst("isAddNew") + "");
		String endDate = ResourceUtility.readEndDate(form.getFirst("endDate"));
		return ResourceUtility.respondAsAdmin(request,
				"grant all projects to user " + userId + " with permission " + permission,
				SecurityAdminUtils::getInstance, (user, adminUtils) -> {
					adminUtils.grantAllProjects(userId, userType,
							AccessPermissionEnum.requireValidLevelName(permission), isAddNew, user, endDate);
					return success();
				});
	}

	/**
	 * Gives everyone who has no access to a project one level on it, for an admin.
	 *
	 * @param request the request, whose session holds the admin
	 * @param form    {@code projectId}, {@code permission} (OWNER, EDIT or
	 *                READ_ONLY) and {@code endDate} (optional, an ISO date and time
	 *                with a zone; missing or blank, the access never ends)
	 * @return 200 when the access is given, 400 with the reason when it cannot be,
	 *         and 403 for a user who is not an admin
	 */
	@POST
	@Path("/grantNewUsersProjectAccess")
	@Produces("application/json")
	public Response grantNewUsersProjectAccess(@Context HttpServletRequest request,
			MultivaluedMap<String, String> form) {
		String permission = WebUtility.inputSQLSanitizer(form.getFirst("permission"));
		String projectId = WebUtility.inputSQLSanitizer(form.getFirst("projectId"));
		String endDate = ResourceUtility.readEndDate(form.getFirst("endDate"));
		return ResourceUtility.respondAsAdmin(request,
				"grant project " + projectId + " to new users with permission " + permission,
				SecurityAdminUtils::getInstance, (user, adminUtils) -> {
					String level = AccessPermissionEnum.requireValidLevelName(permission);
					adminUtils.grantNewUsersProjectAccess(projectId, level, user, endDate);
					return success();
				});
	}

	/**
	 * Get the project users and their permissions
	 *
	 * @param request    the request, whose session holds the signed in user
	 * @param projectId  the project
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
	@Path("getProjectUsers")
	public Response getProjectUsers(@Context HttpServletRequest request, @QueryParam("projectId") String projectId,
			@QueryParam("userId") String userId, @QueryParam("searchTerm") String searchTerm,
			@QueryParam("permission") String permission, @QueryParam("limit") long limit,
			@QueryParam("offset") long offset) {
		String project = WebUtility.inputSQLSanitizer(projectId);
		String id = WebUtility.inputSQLSanitizer(userId);
		String term = WebUtility.inputSQLSanitizer(searchTerm);
		String level = WebUtility.inputSQLSanitizer(permission);
		return ResourceUtility.respondAsAdmin(request, "list the users of project " + project,
				SecurityAdminUtils::getInstance, (user, adminUtils) -> {
					String searchParam = term != null ? term : id;
					List<Map<String, Object>> members = adminUtils.getProjectUsers(project, searchParam, level, limit,
							offset);
					long totalMembers = adminUtils.getProjectUsersCount(project, searchParam, level);
					Map<String, Object> ret = new HashMap<String, Object>();
					ret.put("totalMembers", totalMembers);
					ret.put("members", members);
					return ret;
				});
	}

	/**
	 * Gives a person access to a project, for an admin.
	 *
	 * @param request the request, whose session holds the admin
	 * @param form    {@code projectId}, {@code id} (the person), {@code type}
	 *                (their login type; with none, the id's sole login is used),
	 *                {@code permission} (OWNER, EDIT or READ_ONLY) and
	 *                {@code endDate} (optional, an ISO date and time with a zone;
	 *                missing or blank, the access never ends)
	 * @return 200 when the access is given, 400 with the reason when it cannot be,
	 *         and 403 for a user who is not an admin
	 */
	@POST
	@Produces("application/json")
	@Path("addProjectUserPermission")
	public Response addProjectUserPermission(@Context HttpServletRequest request, MultivaluedMap<String, String> form) {
		String newUserId = WebUtility.inputSQLSanitizer(form.getFirst("id"));
		String newUserType = ResourceUtility.readLoginType(form.getFirst("type"));
		String projectId = WebUtility.inputSQLSanitizer(form.getFirst("projectId"));
		String permission = WebUtility.inputSQLSanitizer(form.getFirst("permission"));
		String endDate = ResourceUtility.readEndDate(form.getFirst("endDate"));
		return ResourceUtility.respondAsAdmin(request,
				"add user " + newUserId + " to project " + projectId + " with permission " + permission,
				SecurityAdminUtils::getInstance, (user, adminUtils) -> {
					String level = AccessPermissionEnum.requireValidLevelName(permission);
					adminUtils.addProjectUser(newUserId, newUserType, projectId, level, user, endDate);
					return success();
				});
	}

	/**
	 * Gives everyone one level on a project, for an admin: people with no access
	 * get it, and people with access change to it.
	 *
	 * @param request the request, whose session holds the admin
	 * @param form    {@code projectId}, {@code permission} (OWNER, EDIT or
	 *                READ_ONLY) and {@code endDate} (optional, an ISO date and time
	 *                with a zone; missing or blank, the people with access keep the
	 *                end date they have and the others get access that never ends)
	 * @return 200 when the access is given, 400 with the reason when it cannot be,
	 *         and 403 for a user who is not an admin
	 */
	@POST
	@Produces("application/json")
	@Path("addAllUsers")
	public Response addAllUsers(@Context HttpServletRequest request, MultivaluedMap<String, String> form) {
		String projectId = WebUtility.inputSQLSanitizer(form.getFirst("projectId"));
		String permission = WebUtility.inputSQLSanitizer(form.getFirst("permission"));
		String endDate = ResourceUtility.readEndDate(form.getFirst("endDate"));
		return ResourceUtility.respondAsAdmin(request,
				"add all users to project " + projectId + " with permission " + permission,
				SecurityAdminUtils::getInstance, (user, adminUtils) -> {
					adminUtils.addAllProjectUsers(projectId, AccessPermissionEnum.requireValidLevelName(permission),
							user, endDate);
					return success();
				});
	}

	/**
	 * Changes a person's access to a project, for an admin.
	 *
	 * @param request the request, whose session holds the admin
	 * @param form    {@code projectId}, {@code id} (the person), {@code type}
	 *                (their login type; with none, the id's sole login is used),
	 *                {@code permission} (optional, OWNER, EDIT or READ_ONLY;
	 *                missing or blank keeps the level the person has) and
	 *                {@code endDate} (optional, an ISO date and time with a zone;
	 *                missing keeps the end date the person has, and blank removes
	 *                it, so the access never ends)
	 * @return 200 when the access is changed, 400 with the reason when it cannot
	 *         be, and 403 for a user who is not an admin
	 */
	@POST
	@Produces("application/json")
	@Path("editProjectUserPermission")
	public Response editProjectUserPermission(@Context HttpServletRequest request,
			MultivaluedMap<String, String> form) {
		String existingUserId = WebUtility.inputSQLSanitizer(form.getFirst("id"));
		String existingUserType = ResourceUtility.readLoginType(form.getFirst("type"));
		String projectId = WebUtility.inputSQLSanitizer(form.getFirst("projectId"));
		String newPermission = WebUtility.inputSQLSanitizer(form.getFirst("permission"));
		String endDate = ResourceUtility.readEndDateOrRemoval(form.getFirst("endDate"));
		return ResourceUtility.respondAsAdmin(request,
				"change the access of user " + existingUserId + " to project " + projectId,
				SecurityAdminUtils::getInstance, (user, adminUtils) -> {
					String level = AccessPermissionEnum.requireValidLevelNameIfPresent(newPermission);
					adminUtils.editProjectUserPermission(existingUserId, existingUserType, projectId, level, user,
							endDate);
					return success();
				});
	}

	/**
	 * Changes many people's access to a project, for an admin.
	 *
	 * @param request the request, whose session holds the admin
	 * @param form    {@code projectId}, {@code userpermissions}, a JSON list of
	 *                rows with {@code userid}, {@code type} (the person's login
	 *                type) and {@code permission} (optional, OWNER, EDIT or
	 *                READ_ONLY; a row without it keeps the person's level), and
	 *                {@code endDate} (optional, for everyone in
	 *                {@code userpermissions}, an ISO date and time with a zone;
	 *                missing keeps the end date each person has, and blank removes
	 *                it, so the access never ends)
	 * @return 200 when the access is changed, 400 with the reason when it cannot
	 *         be, and 403 for a user who is not an admin
	 */
	@POST
	@Produces("application/json")
	@Path("editProjectUserPermissions")
	public Response editProjectUserPermissions(@Context HttpServletRequest request,
			MultivaluedMap<String, String> form) {
		String projectId = WebUtility.inputSQLSanitizer(form.getFirst("projectId"));
		String endDate = ResourceUtility.readEndDateOrRemoval(form.getFirst("endDate"));
		return ResourceUtility.respondAsAdmin(request, "edit the user permissions on project " + projectId,
				SecurityAdminUtils::getInstance, (user, adminUtils) -> {
					List<Map<String, String>> requests = new Gson().fromJson(form.getFirst("userpermissions"),
							List.class);
					AccessPermissionEnum.requireValidLevelNameOnEachRowIfPresent(requests);
					adminUtils.editProjectUserPermissions(projectId, requests, user, endDate);
					return success();
				});
	}

	/**
	 * Changes everyone with access to a project to one level, for an admin.
	 *
	 * @param request the request, whose session holds the admin
	 * @param form    {@code projectId}, {@code permission} (OWNER, EDIT or
	 *                READ_ONLY) and {@code endDate} (optional, an ISO date and time
	 *                with a zone; missing or blank, each person keeps the end date
	 *                they have)
	 * @return 200 when the access is changed, 400 with the reason when it cannot
	 *         be, and 403 for a user who is not an admin
	 */
	@POST
	@Produces("application/json")
	@Path("updateProjectUserPermissions")
	public Response updateProjectUserPermissions(@Context HttpServletRequest request,
			MultivaluedMap<String, String> form) {
		String projectId = WebUtility.inputSQLSanitizer(form.getFirst("projectId"));
		String newPermission = WebUtility.inputSQLSanitizer(form.getFirst("permission"));
		String endDate = ResourceUtility.readEndDate(form.getFirst("endDate"));
		return ResourceUtility.respondAsAdmin(request,
				"change the permission of every user on project " + projectId + " to " + newPermission,
				SecurityAdminUtils::getInstance, (user, adminUtils) -> {
					String level = AccessPermissionEnum.requireValidLevelName(newPermission);
					adminUtils.updateProjectUserPermissions(projectId, level, user, endDate);
					return success();
				});
	}

	/**
	 * Remove user permission for an project
	 *
	 * The person is {@code id}, with their login type as {@code type}; with no
	 * type, the id's sole login is used.
	 *
	 * @param request the request, whose session holds the signed in user
	 * @param form    {@code id}, {@code type} and {@code projectId}
	 * @return the response: {@code success} as true when the change was saved
	 */
	@POST
	@Produces("application/json")
	@Path("removeProjectUserPermission")
	public Response removeProjectUserPermission(@Context HttpServletRequest request,
			MultivaluedMap<String, String> form) {
		String existingUserId = WebUtility.inputSQLSanitizer(form.getFirst("id"));
		String existingUserType = ResourceUtility.readLoginType(form.getFirst("type"));
		String projectId = WebUtility.inputSQLSanitizer(form.getFirst("projectId"));
		return ResourceUtility.respondAsAdmin(request, "remove user " + existingUserId + " from project " + projectId,
				SecurityAdminUtils::getInstance, (user, adminUtils) -> {
					adminUtils.removeProjectUser(existingUserId, existingUserType, projectId);
					return success();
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
		String projectId = WebUtility.inputSQLSanitizer(projectIdInput);
		boolean isTemplate = Boolean.parseBoolean(templateInput);
		return ResourceUtility.respondAsAdmin(request,
				"set the template status of project " + projectId + " to " + isTemplate,
				SecurityAdminUtils::getInstance, (user, adminUtils) -> {
					boolean validTemplate = "true".equalsIgnoreCase(templateInput)
							|| "false".equalsIgnoreCase(templateInput);
					if (projectIdInput == null || projectIdInput.trim().isEmpty() || !validTemplate) {
						throw new IllegalArgumentException("projectId and a true or false template value are required");
					}
					adminUtils.setProjectTemplate(projectId, isTemplate);
					return success();
				});
	}

	/**
	 * Sets whether a project has a login page of its own in its portal, as an
	 * admin, so its portal is served to signed out visitors for them to sign in
	 * there.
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
		String projectId = WebUtility.inputSQLSanitizer(projectIdInput);
		boolean hasCustomLogin = Boolean.parseBoolean(customLoginInput);
		return ResourceUtility.respondAsAdmin(request, "set whether project " + projectId + " has its own login page",
				SecurityAdminUtils::getInstance, (user, adminUtils) -> {
					boolean validCustomLogin = "true".equalsIgnoreCase(customLoginInput)
							|| "false".equalsIgnoreCase(customLoginInput);
					if (projectIdInput == null || projectIdInput.trim().isEmpty() || !validCustomLogin) {
						throw new IllegalArgumentException(
								"projectId and a true or false customLogin value are required");
					}
					adminUtils.setProjectCustomLogin(projectId, hasCustomLogin);
					return success();
				});
	}

	/**
	 * Sets whether a project is public, as an admin. A Digital Twin cannot be made
	 * public.
	 *
	 * @param request the request, whose session holds the signed in user
	 * @param form    {@code projectId}, and {@code public} as true to make it
	 *                public; anything else makes it private
	 * @return the response: {@code success} as true when the change was saved
	 */
	@POST
	@Produces("application/json")
	@Path("setProjectGlobal")
	public Response setProjectGlobal(@Context HttpServletRequest request, MultivaluedMap<String, String> form) {
		String projectId = WebUtility.inputSQLSanitizer(form.getFirst("projectId"));
		boolean isPublic = Boolean.parseBoolean(form.getFirst("public"));
		return ResourceUtility.respondAsAdmin(request,
				"make project " + projectId + (isPublic ? " public" : " private"), SecurityAdminUtils::getInstance,
				(user, adminUtils) -> {
					adminUtils.setProjectGlobal(projectId, isPublic);
					return success();
				});
	}

	/**
	 * Sets whether a project is discoverable to everyone on this SEMOSS instance,
	 * as an admin. People with no access can see a discoverable project and ask for
	 * access. A Digital Twin cannot be made discoverable.
	 *
	 * @param request the request, whose session holds the signed in user
	 * @param form    {@code projectId}, and {@code discoverable} as true to make it
	 *                discoverable; anything else makes it not discoverable
	 * @return the response: {@code success} as true when the change was saved
	 */
	@POST
	@Produces("application/json")
	@Path("setProjectDiscoverable")
	public Response setProjectDiscoverable(@Context HttpServletRequest request, MultivaluedMap<String, String> form) {
		String projectId = WebUtility.inputSQLSanitizer(form.getFirst("projectId"));
		boolean isDiscoverable = Boolean.parseBoolean(form.getFirst("discoverable"));
		return ResourceUtility.respondAsAdmin(request,
				"make project " + projectId + (isDiscoverable ? " discoverable" : " not discoverable"),
				SecurityAdminUtils::getInstance, (user, adminUtils) -> {
					adminUtils.setProjectDiscoverable(projectId, isDiscoverable);
					return success();
				});
	}

	/**
	 * Get users with no access to a given project
	 *
	 * @param request       the request, whose session holds the signed in user
	 * @param projectId     the project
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
	@Path("getProjectUsersNoCredentials")
	public Response getProjectUsersNoCredentials(@Context HttpServletRequest request,
			@QueryParam("projectId") String projectId, @QueryParam("searchTerm") String searchTerm,
			@QueryParam("limit") long limit, @QueryParam("offset") long offset,
			@QueryParam(MicrosoftGraphUserLookup.LOOKUP_PARAM) String msGraphLookup) {
		String project = WebUtility.inputSQLSanitizer(projectId);
		String term = WebUtility.inputSQLSanitizer(searchTerm);
		return ResourceUtility.respondAsAdmin(request, "search for people to add to project " + project,
				SecurityAdminUtils::getInstance, (user, adminUtils) -> {
					// when the directory is not used
					// then we will look at our security db
					if (!MicrosoftGraphUserLookup.useDirectory(msGraphLookup)) {
						return adminUtils.getProjectUsersNoCredentials(project, term, limit, offset);
					}
					try {
						return MsGraphUtility.getProjectUsers(request, user, project, term, limit, offset, true);
					} catch (IllegalAccessException e) {
						// not being signed in to Microsoft is a bad request, not a missing session
						throw new IllegalArgumentException(e.getMessage(), e);
					}
				});
	}

	/**
	 * Approves requests for access to a project, for an admin.
	 *
	 * @param request the request, whose session holds the admin
	 * @param form    {@code projectId}, {@code requests}, a JSON list of rows with
	 *                {@code requestid}, {@code userid}, {@code type} (the person's
	 *                login type) and {@code permission} (OWNER, EDIT or READ_ONLY),
	 *                and {@code endDate} (optional, for everyone in
	 *                {@code requests}, an ISO date and time with a zone; missing,
	 *                the people with access keep the end date they have and the
	 *                others get access that never ends; blank gives everyone access
	 *                that never ends)
	 * @return 200 when the requests are approved, 400 with the reason when they
	 *         cannot be, and 403 for a user who is not an admin
	 */
	@POST
	@Produces("application/json")
	@Path("approveProjectUserAccessRequest")
	public Response approveProjectUserAccessRequest(@Context HttpServletRequest request,
			MultivaluedMap<String, String> form) {
		String projectId = WebUtility.inputSQLSanitizer(form.getFirst("projectId"));
		String endDate = ResourceUtility.readEndDateOrRemoval(form.getFirst("endDate"));
		return ResourceUtility.respondAsAdmin(request, "approve the access requests to project " + projectId,
				SecurityAdminUtils::getInstance, (user, adminUtils) -> {
					// adding user permissions and updating user access requests in bulk
					List<Map<String, Object>> requests = new Gson().fromJson(form.getFirst("requests"), List.class);
					AccessToken token = user.getAccessToken(user.getPrimaryLogin());
					String userId = token.getId();
					String userType = token.getProvider().toString();
					AccessPermissionEnum.requireValidLevelNameOnEachRow(requests);
					adminUtils.approveProjectUserAccessRequests(userId, userType, projectId, requests, endDate);
					return success();
				});
	}

	/**
	 * Denies requests for access to a project, as an admin. They are marked as
	 * denied by the primary login of the admin.
	 *
	 * @param request the request, whose session holds the signed in user
	 * @param form    {@code projectId}, and the ids of the requests as a JSON list
	 *                in {@code requestids}
	 * @return the response: {@code success} as true when the change was saved
	 */
	@POST
	@Produces("application/json")
	@Path("denyProjectUserAccessRequest")
	public Response denyProjectUserAccessRequest(@Context HttpServletRequest request,
			MultivaluedMap<String, String> form) {
		String projectId = WebUtility.inputSQLSanitizer(form.getFirst("projectId"));
		return ResourceUtility.respondAsAdmin(request, "deny the access requests to project " + projectId,
				SecurityAdminUtils::getInstance, (user, adminUtils) -> {
					// updating user access requests in bulk
					List<String> requestids = new Gson().fromJson(form.getFirst("requestids"), List.class);
					AccessToken token = user.getAccessToken(user.getPrimaryLogin());
					String userId = token.getId();
					String userType = token.getProvider().toString();
					adminUtils.denyProjectUserAccessRequests(userId, userType, projectId, requestids);
					return success();
				});
	}

	/**
	 * Gives many people access to a project, for an admin.
	 *
	 * @param request the request, whose session holds the admin
	 * @param form    {@code projectId}, {@code userpermissions}, a JSON list of
	 *                rows with {@code userid}, {@code type} (the person's login
	 *                type), {@code permission} (OWNER, EDIT or READ_ONLY) and
	 *                optionally the person's own {@code endDate}, and
	 *                {@code endDate} (optional, an ISO date and time with a zone,
	 *                for the rows without their own; with neither, the access never
	 *                ends)
	 * @return 200 when the access is given, 400 with the reason when it cannot be,
	 *         and 403 for a user who is not an admin
	 */
	@POST
	@Produces("application/json")
	@Path("addProjectUserPermissions")
	public Response addProjectUserPermissions(@Context HttpServletRequest request,
			MultivaluedMap<String, String> form) {
		String projectId = WebUtility.inputSQLSanitizer(form.getFirst("projectId"));
		String endDate = ResourceUtility.readEndDate(form.getFirst("endDate"));
		return ResourceUtility.respondAsAdmin(request, "add user permissions to project " + projectId,
				SecurityAdminUtils::getInstance, (user, adminUtils) -> {
					// adding user permissions in bulk
					List<Map<String, String>> permission = new Gson().fromJson(form.getFirst("userpermissions"),
							List.class);
					AccessPermissionEnum.requireValidLevelNameOnEachRow(permission);
					// users picked from the Microsoft directory may not be in the security db yet
					if (MicrosoftGraphUserLookup.isEnabled()) {
						MicrosoftGraphUserLookup.addMissingUsers(user, permission);
					}
					adminUtils.addProjectUserPermissions(projectId, permission, user, endDate);
					return success();
				});
	}

	/**
	 * Remove user permissions for a project, in bulk
	 *
	 * {@code ids} lists the people, each a user id or an object with an {@code id}
	 * and a {@code type}, their login type; with no type, the id's sole login is
	 * used.
	 *
	 * @param request the request, whose session holds the signed in user
	 * @param form    {@code ids} as a JSON list, and {@code projectId}
	 * @return the response: {@code success} as true when the change was saved
	 */
	@POST
	@Produces("application/json")
	@Path("removeProjectUserPermissions")
	public Response removeProjectUserPermissions(@Context HttpServletRequest request,
			MultivaluedMap<String, String> form) {
		String projectId = WebUtility.inputSQLSanitizer(form.getFirst("projectId"));
		return ResourceUtility.respondAsAdmin(request, "remove users from project " + projectId,
				SecurityAdminUtils::getInstance, (user, adminUtils) -> {
					List<Pair<String, String>> logins = ResourceUtility.readLogins(form.getFirst("ids"));
					adminUtils.removeProjectUsers(logins, projectId);
					return success();
				});
	}

	/**
	 * Builds the response body the endpoints here send when a change was saved.
	 *
	 * @return the body of a change that was made
	 */
	private static Map<String, Object> success() {
		Map<String, Object> ret = new HashMap<String, Object>();
		ret.put("success", true);
		return ret;
	}

	/**
	 * Lists the apps, agents and engines a project gives a permission to, in admin
	 * mode.
	 *
	 * @param request   the request, whose session holds the admin
	 * @param projectId the project
	 * @return one entry for each app and engine, with its id, catalog type
	 *         ({@code PROJECT} for an app or an agent), name and subtype, and its
	 *         level and end date; 403 for a user who is not an admin
	 */
	@GET
	@Produces("application/json")
	@Path("getProjectDelegatedPermissions")
	public Response getProjectDelegatedPermissions(@Context HttpServletRequest request,
			@QueryParam("projectId") String projectId) {
		String id = WebUtility.inputSanitizer(projectId);
		return ResourceUtility.respondAsAdmin(request,
				"list the apps and engines project " + id + " gives a permission to", SecurityAdminUtils::getInstance,
				(user, adminUtils) -> adminUtils.getProjectDelegatedPermissions(id));
	}

	/**
	 * Gives an app or an agent a permission on any project, or changes the one it
	 * has, in admin mode. A project gives access to apps and agents only.
	 *
	 * @param request the request, whose session holds the admin
	 * @param form    {@code projectId}, {@code granteeEngineId},
	 *                {@code granteeEngineType} ({@code PROJECT}),
	 *                {@code permission} (READ_ONLY or EDIT; missing or blank keeps
	 *                the level the grantee has, and is refused when it has none)
	 *                and {@code endDate} (optional, an ISO date and time with a
	 *                zone; missing keeps the end date the grantee has, and blank
	 *                removes it, so the access never ends)
	 * @return 200 when the permission is saved, 400 with the reason when it cannot
	 *         be, and 403 for a user who is not an admin
	 */
	@POST
	@Produces("application/json")
	@Path("setProjectDelegatedPermission")
	public Response setProjectDelegatedPermission(@Context HttpServletRequest request,
			MultivaluedMap<String, String> form) {
		String projectId = WebUtility.inputSanitizer(form.getFirst("projectId"));
		String granteeEngineId = WebUtility.inputSanitizer(form.getFirst("granteeEngineId"));
		String granteeEngineType = WebUtility.inputSanitizer(form.getFirst("granteeEngineType"));
		String permission = WebUtility.inputSanitizer(form.getFirst("permission"));
		String endDate = ResourceUtility.readEndDateOrRemoval(form.getFirst("endDate"));
		String action = "set the access of " + granteeEngineType + " " + granteeEngineId + " to project " + projectId;
		return ResourceUtility.respondAsAdmin(request, action, SecurityAdminUtils::getInstance, (user, adminUtils) -> {
			String level = AccessPermissionEnum.requireValidLevelNameIfPresent(permission);
			adminUtils.setProjectDelegatedPermission(granteeEngineId, granteeEngineType, projectId, level, user,
					endDate);
			Map<String, Object> ret = new HashMap<>();
			ret.put("success", true);
			return ret;
		});
	}

	/**
	 * Takes away the permission a project gives an app, an agent or an engine, in
	 * admin mode.
	 *
	 * @param request the request, whose session holds the admin
	 * @param form    {@code projectId}, {@code granteeEngineId} and
	 *                {@code granteeEngineType}
	 * @return 200 when the permission is taken away, 400 with the reason when it
	 *         cannot be, and 403 for a user who is not an admin
	 */
	@POST
	@Produces("application/json")
	@Path("removeProjectDelegatedPermission")
	public Response removeProjectDelegatedPermission(@Context HttpServletRequest request,
			MultivaluedMap<String, String> form) {
		String projectId = WebUtility.inputSanitizer(form.getFirst("projectId"));
		String granteeEngineId = WebUtility.inputSanitizer(form.getFirst("granteeEngineId"));
		String granteeEngineType = WebUtility.inputSanitizer(form.getFirst("granteeEngineType"));
		String action = "take away the access of " + granteeEngineType + " " + granteeEngineId + " to project "
				+ projectId;
		return ResourceUtility.respondAsAdmin(request, action, SecurityAdminUtils::getInstance, (user, adminUtils) -> {
			adminUtils.removeProjectDelegatedPermission(granteeEngineId, granteeEngineType, projectId, user);
			Map<String, Object> ret = new HashMap<>();
			ret.put("success", true);
			return ret;
		});
	}

}
