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

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.javatuples.Pair;

import com.google.gson.Gson;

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
import prerna.auth.utils.AbstractSecurityUtils;
import prerna.auth.utils.CatalogAdminSettings;
import prerna.auth.utils.CatalogAdminSettings.Operation;
import prerna.auth.utils.SecurityAdminUtils;
import prerna.auth.utils.SecurityInsightUtils;
import prerna.auth.utils.SecurityProjectUtils;
import prerna.semoss.web.services.local.ResourceUtility;
import prerna.web.services.util.WebUtility;

@Path("/auth/insight")
@PermitAll
public class InsightAuthorizationResource {

	private static final String ADMINS_ONLY = "This functionality is limited to only admins";

	/**
	 * Get the insights of user
	 * 
	 * @param request
	 * @param form
	 * @return
	 */
	@GET
	@Produces("application/json")
	@Path("getInsights")
	public Response getInsights(@Context HttpServletRequest request, @QueryParam("projectId") String projectId,
			@QueryParam("searchTerm") String searchTerm, @QueryParam("limit") String limit,
			@QueryParam("offset") String offset) {
		String project = WebUtility.inputSanitizer(projectId);
		String term = WebUtility.inputSQLSanitizer(searchTerm);
		String offsetValue = WebUtility.inputSanitizer(offset);
		String limitValue = WebUtility.inputSanitizer(limit);
		return ResourceUtility.respond(request, "search their insights", user -> {
			// A blank project id searches the insights of every project
			List<String> projectFilter = null;
			if (project != null && !project.trim().isEmpty()) {
				projectFilter = new ArrayList<>();
				projectFilter.add(project.trim());
			}
			return SecurityInsightUtils.searchUserInsights(user, projectFilter, term, false, null, null, limitValue,
					offsetValue);
		});
	}

	/**
	 * Get the insights the user can edit in the project
	 * 
	 * @param request
	 * @param form
	 * @return
	 */
	@GET
	@Produces("application/json")
	@Path("getProjectInsights")
	public Response getProjectInsights(@Context HttpServletRequest request, @QueryParam("projectId") String projectId,
			@QueryParam("searchTerm") String searchTerm) {
		String project = WebUtility.inputSanitizer(projectId);
		return ResourceUtility.respond(request, "list the insights they can edit in project " + project,
				user -> SecurityInsightUtils.getUserEditableInsights(user, project));
	}

	/**
	 * Get the user insight permissions for a given insight
	 * 
	 * @param request
	 * @param form
	 * @return
	 */
	@GET
	@Produces("application/json")
	@Path("getUserInsightPermission")
	public Response getUserInsightPermission(@Context HttpServletRequest request,
			@QueryParam("projectId") String projectId, @QueryParam("insightId") String insightId) {
		String project = WebUtility.inputSanitizer(projectId);
		String insight = WebUtility.inputSanitizer(insightId);
		return ResourceUtility.respond(request,
				"read their permission on insight " + insight + " of project " + project, user -> {
					String permission = SecurityInsightUtils.getActualUserInsightPermission(user, project, insight);
					if (permission == null) {
						throw new IllegalAccessException("User does not have access to this insight");
					}

					Map<String, String> ret = new HashMap<>();
					ret.put("permission", permission);
					return ret;
				});
	}

	/**
	 * Get the user insight permissions for a given insight
	 * 
	 * @param request
	 * @param form
	 * @return
	 */
	@GET
	@Produces("application/json")
	@Path("getInsightUsers")
	public Response getInsightUsers(@Context HttpServletRequest request, @QueryParam("projectId") String projectId,
			@QueryParam("insightId") String insightId, @QueryParam("userId") String userId,
			@QueryParam("permission") String permission, @QueryParam("limit") long limit,
			@QueryParam("offset") long offset) {
		String project = WebUtility.inputSanitizer(projectId);
		String memberId = WebUtility.inputSQLSanitizer(userId);
		String insight = WebUtility.inputSanitizer(insightId);
		String memberPermission = WebUtility.inputSanitizer(permission);
		return ResourceUtility.respond(request, "list the users of insight " + insight + " of project " + project,
				user -> {
					List<Map<String, Object>> members = SecurityInsightUtils.getInsightUsers(user, project, insight,
							memberId, memberPermission, limit, offset);
					long totalMembers = SecurityInsightUtils.getInsightUsersCount(user, project, insight, memberId,
							memberPermission);
					Map<String, Object> ret = new HashMap<>();
					ret.put("totalMembers", totalMembers);
					ret.put("members", members);
					return ret;
				});
	}

	/**
	 * Gives a person access to an insight. A person with no access to its project
	 * gets Read-Only access to the project too, with the same end date.
	 *
	 * @param request the request, whose session holds the user
	 * @param form    {@code projectId}, {@code insightId}, {@code id} (the person),
	 *                {@code type} (their login type; with none, the id's sole login
	 *                is used), {@code permission} (OWNER, EDIT or READ_ONLY) and
	 *                {@code endDate} (optional, an ISO date and time with a zone;
	 *                missing or blank, the access never ends)
	 * @return 200 when the access is given, 400 with the reason when it cannot be,
	 *         and 403 when only admins may give it or the user may not give access
	 *         to the project
	 */
	@POST
	@Produces("application/json")
	@Path("addInsightUserPermission")
	public Response addInsightUserPermission(@Context HttpServletRequest request, MultivaluedMap<String, String> form) {
		String newUserId = WebUtility.inputSQLSanitizer(form.getFirst("id"));
		String newUserType = ResourceUtility.readLoginType(form.getFirst("type"));
		String projectId = WebUtility.inputSanitizer(form.getFirst("projectId"));
		String insightId = WebUtility.inputSanitizer(form.getFirst("insightId"));
		String permission = WebUtility.inputSanitizer(form.getFirst("permission"));
		String endDate = ResourceUtility.readEndDate(form.getFirst("endDate"));
		return ResourceUtility.respond(request,
				"add user " + newUserId + " to insight " + insightId + " of project " + projectId, user -> {
					boolean isAdmin = SecurityAdminUtils.userIsAdmin(user);
					// One admin-only add setting covers every insight; the user's own
					// level on the insight is checked when the change is saved
					if (AbstractSecurityUtils.adminOnlyInsightAddAccess() && !isAdmin) {
						throw new IllegalAccessException(ADMINS_ONLY);
					}
					String level = AccessPermissionEnum.requireValidLevelName(permission);
					// a person with no access to the project also gets Read-Only access to it,
					// which the project's own admin-only add setting governs
					if (!isAdmin && CatalogAdminSettings.adminOnlyForProject(projectId, Operation.ADD_ACCESS)
							&& SecurityProjectUtils.getUserProjectPermission(newUserId, newUserType,
									projectId) == null) {
						throw new IllegalAccessException(ADMINS_ONLY);
					}
					SecurityInsightUtils.addInsightUserWithProjectAccess(user, newUserId, newUserType, projectId,
							insightId, level, endDate);

					Map<String, Object> ret = new HashMap<>();
					ret.put("success", true);
					return ret;
				});
	}

	/**
	 * Changes a person's access to an insight.
	 *
	 * @param request the request, whose session holds the user
	 * @param form    {@code projectId}, {@code insightId}, {@code id} (the person),
	 *                {@code type} (their login type; with none, the id's sole login
	 *                is used), {@code permission} (optional, OWNER, EDIT or
	 *                READ_ONLY; missing or blank keeps the level the person has)
	 *                and {@code endDate} (optional, an ISO date and time with a
	 *                zone; missing keeps the end date the person has, and blank
	 *                removes it, so the access never ends)
	 * @return 200 when the access is changed, 400 with the reason when it cannot
	 *         be, and 403 for a user who may not change it
	 */
	@POST
	@Produces("application/json")
	@Path("editInsightUserPermission")
	public Response editInsightUserPermission(@Context HttpServletRequest request,
			MultivaluedMap<String, String> form) {
		String existingUserId = WebUtility.inputSQLSanitizer(form.getFirst("id"));
		String existingUserType = ResourceUtility.readLoginType(form.getFirst("type"));
		String projectId = WebUtility.inputSanitizer(form.getFirst("projectId"));
		String insightId = WebUtility.inputSanitizer(form.getFirst("insightId"));
		String newPermission = WebUtility.inputSanitizer(form.getFirst("permission"));
		String endDate = ResourceUtility.readEndDateOrRemoval(form.getFirst("endDate"));
		return ResourceUtility.respond(request, "edit the permission of user " + existingUserId + " on insight "
				+ insightId + " of project " + projectId, user -> {
					if (AbstractSecurityUtils.adminOnlyInsightAddAccess() && !SecurityAdminUtils.userIsAdmin(user)) {
						throw new IllegalAccessException(ADMINS_ONLY);
					}
					SecurityInsightUtils.editInsightUserPermission(user, existingUserId, existingUserType, projectId,
							insightId, AccessPermissionEnum.requireValidLevelNameIfPresent(newPermission), endDate);

					Map<String, Object> ret = new HashMap<>();
					ret.put("success", true);
					return ret;
				});
	}

	/**
	 * Changes many people's access to an insight.
	 *
	 * @param request the request, whose session holds the user
	 * @param form    {@code projectId}, {@code insightId}, {@code userpermissions},
	 *                a JSON list of rows with {@code userid}, {@code type} (the
	 *                person's login type) and {@code permission} (optional, OWNER,
	 *                EDIT or READ_ONLY; a row without it keeps the person's level),
	 *                and {@code endDate} (optional, for everyone in
	 *                {@code userpermissions}, an ISO date and time with a zone;
	 *                missing keeps the end date each person has, and blank removes
	 *                it, so the access never ends)
	 * @return 200 when the access is changed, 400 with the reason when it cannot
	 *         be, and 403 for a user who may not change access to the insight
	 */
	@POST
	@Produces("application/json")
	@Path("editInsightUserPermissions")
	public Response editInsightUserPermissions(@Context HttpServletRequest request,
			MultivaluedMap<String, String> form) {
		String projectId = WebUtility.inputSanitizer(form.getFirst("projectId"));
		String insightId = WebUtility.inputSanitizer(form.getFirst("insightId"));
		String endDate = ResourceUtility.readEndDateOrRemoval(form.getFirst("endDate"));
		return ResourceUtility.respond(request,
				"edit the permissions of users on insight " + insightId + " of project " + projectId, user -> {
					if (AbstractSecurityUtils.adminOnlyInsightAddAccess() && !SecurityAdminUtils.userIsAdmin(user)) {
						throw new IllegalAccessException(ADMINS_ONLY);
					}

					List<Map<String, String>> requests = new Gson().fromJson(form.getFirst("userpermissions"),
							List.class);
					AccessPermissionEnum.requireValidLevelNameOnEachRowIfPresent(requests);
					SecurityInsightUtils.editInsightUserPermissions(user, projectId, insightId, requests, endDate);

					Map<String, Object> ret = new HashMap<>();
					ret.put("success", true);
					return ret;
				});
	}

	/**
	 * Remove user permission for an insight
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
	@Path("removeInsightUserPermission")
	public Response removeInsightUserPermission(@Context HttpServletRequest request,
			MultivaluedMap<String, String> form) {
		String existingUserId = WebUtility.inputSQLSanitizer(form.getFirst("id"));
		String existingUserType = ResourceUtility.readLoginType(form.getFirst("type"));
		String projectId = WebUtility.inputSanitizer(form.getFirst("projectId"));
		String insightId = WebUtility.inputSanitizer(form.getFirst("insightId"));
		return ResourceUtility.respond(request,
				"remove user " + existingUserId + " from insight " + insightId + " of project " + projectId, user -> {
					if (AbstractSecurityUtils.adminOnlyInsightAddAccess() && !SecurityAdminUtils.userIsAdmin(user)) {
						throw new IllegalAccessException(ADMINS_ONLY);
					}
					SecurityInsightUtils.removeInsightUser(user, existingUserId, existingUserType, projectId,
							insightId);

					Map<String, Object> ret = new HashMap<>();
					ret.put("success", true);
					return ret;
				});
	}

	/**
	 * Set the insight global
	 * 
	 * @param request
	 * @param form
	 * @return
	 */
	@POST
	@Produces("application/json")
	@Path("setInsightGlobal")
	public Response setInsightGlobal(@Context HttpServletRequest request, MultivaluedMap<String, String> form) {
		String projectId = WebUtility.inputSanitizer(form.getFirst("projectId"));
		String insightId = WebUtility.inputSanitizer(form.getFirst("insightId"));
		boolean isPublic = Boolean.parseBoolean(form.getFirst("isPublic"));
		String visibility = isPublic ? "public" : "private";
		return ResourceUtility.respond(request,
				"make insight " + insightId + " of project " + projectId + " " + visibility, user -> {
					// The admin-only setting covers making an insight public only; for
					// either change, setInsightGlobalWithinProject checks that the user
					// owns the insight
					if (isPublic && AbstractSecurityUtils.adminOnlyInsightSetPublic()
							&& !SecurityAdminUtils.userIsAdmin(user)) {
						throw new IllegalAccessException("Only an admin can set an insight as public");
					}

					SecurityInsightUtils.setInsightGlobalWithinProject(user, projectId, insightId, isPublic);

					/*
					 * BELOW COMMENTED OUT IS INVALID LOGIC WE DO NOT WANT TO MAKE IT HIDDEN IN
					 * INSIGHTS DB THAT WILL RESULT IN IT NOT BEING LOADED TO SECURITY AT ALL
					 */

					// also update in the app itself
					// so it is properly synchronized with the security db
//					ClusterUtil.reactorPullInsightsDB(appId);
//					IEngine app = Utility.getEngine(appId);
//					InsightAdministrator admin = new InsightAdministrator(app.getInsightDatabase());
//					admin.updateInsightGlobal(insightId, !isPublic);
//					ClusterUtil.reactorPushInsightDB(appId);

					Map<String, Object> ret = new HashMap<>();
					ret.put("success", true);
					return ret;
				});
	}

	/**
	 * Set the insight as favorited by the user
	 * 
	 * @param request
	 * @param form
	 * @param appId
	 * @return
	 */
	@POST
	@Produces("application/json")
	@Path("setInsightFavorite")
	public Response setInsightFavorite(@Context HttpServletRequest request, MultivaluedMap<String, String> form,
			String appId) {
		String projectId = WebUtility.inputSanitizer(form.getFirst("projectId"));
		String insightId = WebUtility.inputSanitizer(form.getFirst("insightId"));
		boolean isFavorite = Boolean.parseBoolean(form.getFirst("isFavorite"));
		String favorite = isFavorite ? "favorite" : "unfavorite";
		return ResourceUtility.respond(request, favorite + " insight " + insightId + " of project " + projectId,
				user -> {
					SecurityInsightUtils.setInsightFavorite(user, projectId, insightId, isFavorite);

					Map<String, Object> ret = new HashMap<>();
					ret.put("success", true);
					return ret;
				});
	}

	/**
	 * Set the insight visibility for the user to be seen
	 * 
	 * @param request
	 * @param form
	 * @return
	 */
	@POST
	@Produces("application/json")
	@Path("setInsightVisibility")
	public Response setInsightVisibility(@Context HttpServletRequest request, MultivaluedMap<String, String> form) {
		String projectId = WebUtility.inputSanitizer(form.getFirst("projectId"));
		String insightId = WebUtility.inputSanitizer(form.getFirst("insightId"));
		boolean visible = Boolean.parseBoolean(form.getFirst("visibility"));
		String action = (visible ? "show" : "hide") + " insight " + insightId + " of project " + projectId;
		return ResourceUtility.respond(request, action, user -> {
			SecurityInsightUtils.setInsightVisibility(user, projectId, insightId, visible);
			return true;
		});
	}

	/**
	 * Get the users with no access to a given insight
	 * 
	 * @param request
	 * @param form
	 * @return
	 */
	@GET
	@Produces("application/json")
	@Path("getInsightUsersNoCredentials")
	public Response getInsightUsersNoCredentials(@Context HttpServletRequest request,
			@QueryParam("projectId") String projectId, @QueryParam("insightId") String insightId,
			@QueryParam("searchTerm") String searchTerm, @QueryParam("limit") long limit,
			@QueryParam("offset") long offset) {
		String project = WebUtility.inputSanitizer(projectId);
		String insight = WebUtility.inputSanitizer(insightId);
		String term = WebUtility.inputSQLSanitizer(searchTerm);
		return ResourceUtility.respond(request,
				"list the users without access to insight " + insight + " of project " + project,
				user -> SecurityInsightUtils.getInsightUsersNoCredentials(user, project, insight, term, limit, offset));
	}

	/**
	 * Gives many people access to an insight.
	 *
	 * @param request the request, whose session holds the user
	 * @param form    {@code projectId}, {@code insightId}, {@code userpermissions},
	 *                a JSON list of rows with {@code userid}, {@code type} (the
	 *                person's login type) and {@code permission} (OWNER, EDIT or
	 *                READ_ONLY), and {@code endDate} (optional, for everyone in
	 *                {@code userpermissions}, an ISO date and time with a zone;
	 *                missing or blank, the access never ends)
	 * @return 200 when the access is given, 400 with the reason when it cannot be,
	 *         and 403 when only admins may give it
	 */
	@POST
	@Produces("application/json")
	@Path("addInsightUserPermissions")
	public Response addInsightUserPermissions(@Context HttpServletRequest request,
			MultivaluedMap<String, String> form) {
		String projectId = WebUtility.inputSanitizer(form.getFirst("projectId"));
		String insightId = WebUtility.inputSanitizer(form.getFirst("insightId"));
		String endDate = ResourceUtility.readEndDate(form.getFirst("endDate"));
		return ResourceUtility.respond(request, "add users to insight " + insightId + " of project " + projectId,
				user -> {
					if (AbstractSecurityUtils.adminOnlyInsightAddAccess() && !SecurityAdminUtils.userIsAdmin(user)) {
						throw new IllegalAccessException(ADMINS_ONLY);
					}

					// adding user permissions in bulk
					List<Map<String, String>> permission = new Gson().fromJson(form.getFirst("userpermissions"),
							List.class);
					AccessPermissionEnum.requireValidLevelNameOnEachRow(permission);
					SecurityInsightUtils.addInsightUserPermissions(user, projectId, insightId, permission, endDate);

					Map<String, Object> ret = new HashMap<>();
					ret.put("success", true);
					return ret;
				});
	}

	/**
	 * Remove user permissions for insight, in bulk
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
	@Path("removeInsightUserPermissions")
	public Response removeInsightUserPermissions(@Context HttpServletRequest request,
			MultivaluedMap<String, String> form) {
		String projectId = WebUtility.inputSanitizer(form.getFirst("projectId"));
		String insightId = WebUtility.inputSanitizer(form.getFirst("insightId"));
		return ResourceUtility.respond(request, "remove users from insight " + insightId + " of project " + projectId,
				user -> {
					List<Pair<String, String>> logins = ResourceUtility.readLogins(form.getFirst("ids"));

					if (AbstractSecurityUtils.adminOnlyInsightAddAccess() && !SecurityAdminUtils.userIsAdmin(user)) {
						throw new IllegalAccessException(ADMINS_ONLY);
					}

					SecurityInsightUtils.removeInsightUsers(user, logins, projectId, insightId);

					Map<String, Object> ret = new HashMap<>();
					ret.put("success", true);
					return ret;
				});
	}

	/**
	 * Approves requests for access to an insight.
	 *
	 * @param request the request, whose session holds the user
	 * @param form    {@code projectId}, {@code insightId}, {@code requests}, a JSON
	 *                list of rows with {@code requestid}, {@code userid},
	 *                {@code type} (the person's login type) and {@code permission}
	 *                (OWNER, EDIT or READ_ONLY), and {@code endDate} (optional, for
	 *                everyone in {@code requests}, an ISO date and time with a
	 *                zone; missing, the people with access keep the end date they
	 *                have and the others get access that never ends; blank gives
	 *                everyone access that never ends)
	 * @return 200 when the requests are approved, 400 with the reason when they
	 *         cannot be, and 403 for a user who may not approve them
	 */
	@POST
	@Produces("application/json")
	@Path("approveInsightUserAccessRequest")
	public Response approveInsightUserAccessRequest(@Context HttpServletRequest request,
			MultivaluedMap<String, String> form) {
		String projectId = WebUtility.inputSanitizer(form.getFirst("projectId"));
		String insightId = WebUtility.inputSanitizer(form.getFirst("insightId"));
		String endDate = ResourceUtility.readEndDateOrRemoval(form.getFirst("endDate"));
		return ResourceUtility.respond(request,
				"approve requests for access to insight " + insightId + " of project " + projectId, user -> {
					if (AbstractSecurityUtils.adminOnlyInsightAddAccess() && !SecurityAdminUtils.userIsAdmin(user)) {
						throw new IllegalAccessException(ADMINS_ONLY);
					}

					// adding user permissions and updating user access requests in bulk
					List<Map<String, String>> requests = new Gson().fromJson(form.getFirst("requests"), List.class);
					SecurityInsightUtils.approveInsightUserAccessRequests(user, projectId, insightId,
							AccessPermissionEnum.requireValidLevelNameOnEachRow(requests), endDate);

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
	@Path("denyInsightUserAccessRequest")
	public Response denyInsightUserAccessRequest(@Context HttpServletRequest request,
			MultivaluedMap<String, String> form) {
		String projectId = WebUtility.inputSanitizer(form.getFirst("projectId"));
		String insightId = WebUtility.inputSanitizer(form.getFirst("insightId"));
		return ResourceUtility.respond(request,
				"deny requests for access to insight " + insightId + " of project " + projectId, user -> {
					if (AbstractSecurityUtils.adminOnlyInsightAddAccess() && !SecurityAdminUtils.userIsAdmin(user)) {
						throw new IllegalAccessException(ADMINS_ONLY);
					}

					// updating user access requests in bulk
					List<String> requestIds = new Gson().fromJson(form.getFirst("requestIds"), List.class);
					requestIds = WebUtility.inputSanitizer(requestIds);
					SecurityInsightUtils.denyInsightUserAccessRequests(user, projectId, insightId, requestIds);

					Map<String, Object> ret = new HashMap<>();
					ret.put("success", true);
					return ret;
				});
	}
}
