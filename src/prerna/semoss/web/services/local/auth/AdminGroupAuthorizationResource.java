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

import java.util.List;

import jakarta.annotation.security.PermitAll;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.Response;
import prerna.auth.AccessPermissionEnum;
import prerna.auth.AuthProvider;
import prerna.auth.utils.AdminSecurityGroupUtils;
import prerna.auth.utils.SecurityGroupManagerUtils;
import prerna.auth.utils.SecurityModelUsageLimitUtils;
import prerna.graph.utility.MsGraphUtility;
import prerna.io.connector.ms.MicrosoftGraphUserLookup;
import prerna.semoss.web.services.local.ResourceUtility;
import prerna.util.ValueUtils;
import prerna.web.services.util.WebUtility;

/**
 * Groups for admins: creating, editing and deleting them, their members and
 * managers, and the projects and engines they can use. Each endpoint runs
 * through {@link ResourceUtility#respondAsAdmin} with
 * {@link AdminSecurityGroupUtils#getInstance}, which is the one admin check: a
 * caller with no session is answered with 401 and a user who is not an admin
 * with 403 before the endpoint does anything, and the endpoint gets the admin
 * group utilities.
 */
@Path("/auth/admin/group")
@PermitAll
public class AdminGroupAuthorizationResource {

	private static final String GROUP_ID_REQUIRED = "Must define the group id";
	private static final String GROUP_ID_PARAM_REQUIRED = "The group id ('groupId') cannot be null or empty";
	private static final String USER_ID_PARAM_REQUIRED = "The user id ('userId') cannot be null or empty";
	private static final String USER_TYPE_PARAM_REQUIRED = "The user login type ('type') cannot be null or empty";
	/** The form field for a team limit on a model, as JSON */
	private static final String USAGE_LIMIT = "usageLimit";

	///////////////////////////////////////////////////////////////

	/*
	 * Groups
	 */

	@GET
	@Path("/getGroups")
	@Produces("application/json")
	public Response getGroups(@Context HttpServletRequest request, @QueryParam("searchTerm") String searchTerm,
			@QueryParam("limit") long limit, @QueryParam("offset") long offset) {
		String term = WebUtility.inputSQLSanitizer(searchTerm);
		return ResourceUtility.respondAsAdmin(request, "list the groups", AdminSecurityGroupUtils::getInstance,
				(user, adminGroupUtils) -> adminGroupUtils.getGroups(term, limit, offset));
	}

	@GET
	@Path("/getGroupDetails")
	@Produces("application/json")
	public Response getGroupDetails(@Context HttpServletRequest request, @QueryParam("groupId") String groupId,
			@QueryParam("type") String type) {
		String group = WebUtility.inputSQLSanitizer(groupId);
		String groupType = AuthProvider.getProviderLabel(WebUtility.inputSQLSanitizer(type));
		return ResourceUtility.respondAsAdmin(request, "read the details of group " + group,
				AdminSecurityGroupUtils::getInstance,
				(user, adminGroupUtils) -> adminGroupUtils.getGroupDetails(group, groupType));
	}

	@GET
	@Path("/getNumGroups")
	@Produces("application/json")
	public Response getNumGroups(@Context HttpServletRequest request, @QueryParam("searchTerm") String searchTerm) {
		String term = WebUtility.inputSQLSanitizer(searchTerm);
		return ResourceUtility.respondAsAdmin(request, "count the groups", AdminSecurityGroupUtils::getInstance,
				(user, adminGroupUtils) -> {
					Long numGroups = adminGroupUtils.getNumGroups(term);
					return numGroups == null ? Long.valueOf(0) : numGroups;
				});
	}

	@POST
	@Produces("application/json")
	@Path("/addGroup")
	public Response addGroup(@Context HttpServletRequest request) {
		String groupId = WebUtility.inputSQLSanitizer(request.getParameter("groupId"));
		String groupType = AuthProvider.getProviderLabel(WebUtility.inputSQLSanitizer(request.getParameter("type")));
		String description = WebUtility.inputSanitizer(request.getParameter("description"));
		return ResourceUtility.respondAsAdmin(request, "add group " + groupId, AdminSecurityGroupUtils::getInstance,
				(user, adminGroupUtils) -> {
					String id = ValueUtils.requireNonBlank(groupId, "The group id cannot be null or empty");
					String type = ValueUtils.requireNonBlank(groupType, "The group type cannot be null");
					adminGroupUtils.addGroup(user, id, type, description == null ? "" : description.trim());
					return true;
				});
	}

	@POST
	@Produces("application/json")
	@Path("/deleteGroup")
	public Response deleteGroup(@Context HttpServletRequest request) {
		String groupId = WebUtility.inputSQLSanitizer(request.getParameter("groupId"));
		String groupType = AuthProvider.getProviderLabel(WebUtility.inputSQLSanitizer(request.getParameter("type")));
		return ResourceUtility.respondAsAdmin(request, "delete group " + groupId, AdminSecurityGroupUtils::getInstance,
				(user, adminGroupUtils) -> {
					adminGroupUtils.deleteGroupAndPropagate(
							ValueUtils.requireNonBlank(groupId, "The group id cannot be null or empty"), groupType);
					return true;
				});
	}

	@POST
	@Produces("application/json")
	@Path("/editGroupDetails")
	public Response editGroupDetails(@Context HttpServletRequest request) {
		String groupId = WebUtility.inputSQLSanitizer(request.getParameter("groupId"));
		String newGroupId = WebUtility.inputSQLSanitizer(request.getParameter("newGroupId"));
		String groupType = AuthProvider.getProviderLabel(WebUtility.inputSQLSanitizer(request.getParameter("type")));
		String newDescription = WebUtility.inputSanitizer(request.getParameter("newDescription"));
		return ResourceUtility.respondAsAdmin(request, "edit group " + groupId, AdminSecurityGroupUtils::getInstance,
				(user, adminGroupUtils) -> {
					String id = ValueUtils.requireNonBlank(groupId, "The group id cannot be null or empty");
					String newId = ValueUtils.requireNonBlank(newGroupId, "The new group id cannot be null or empty");
					String type = ValueUtils.requireNonBlank(groupType, "The group type cannot be null");
					adminGroupUtils.editGroupDetailsAndPropagate(user, id, type, newId, newDescription);
					return true;
				});
	}

	/*
	 * Group Members For Custom Groups
	 */

	@GET
	@Path("/getGroupMembers")
	@Produces("application/json")
	public Response getGroupMembers(@Context HttpServletRequest request, @QueryParam("groupId") String groupId,
			@QueryParam("searchTerm") String searchTerm, @QueryParam("limit") long limit,
			@QueryParam("offset") long offset) {
		String group = WebUtility.inputSQLSanitizer(groupId);
		String term = WebUtility.inputSQLSanitizer(searchTerm);
		return ResourceUtility.respondAsAdmin(request, "list the members of group " + group,
				AdminSecurityGroupUtils::getInstance, (user, adminGroupUtils) -> adminGroupUtils
						.getGroupMembers(ValueUtils.requireNonBlank(group, GROUP_ID_REQUIRED), term, limit, offset));
	}

	@GET
	@Path("/getNumMembersInGroup")
	@Produces("application/json")
	public Response getNumMembersInGroup(@Context HttpServletRequest request, @QueryParam("groupId") String groupId,
			@QueryParam("searchTerm") String searchTerm) {
		String group = WebUtility.inputSQLSanitizer(groupId);
		String term = WebUtility.inputSQLSanitizer(searchTerm);
		return ResourceUtility.respondAsAdmin(request, "count the members of group " + group,
				AdminSecurityGroupUtils::getInstance, (user, adminGroupUtils) -> adminGroupUtils
						.getNumMembersInGroup(ValueUtils.requireNonBlank(group, GROUP_ID_REQUIRED), term));
	}

	@GET
	@Path("/getNonGroupMembers")
	@Produces("application/json")
	public Response getNonGroupMembers(@Context HttpServletRequest request, @QueryParam("groupId") String groupId,
			@QueryParam("searchTerm") String searchTerm, @QueryParam("limit") long limit,
			@QueryParam("offset") long offset,
			@QueryParam(MicrosoftGraphUserLookup.LOOKUP_PARAM) String msGraphLookup) {
		String group = WebUtility.inputSQLSanitizer(groupId);
		String term = WebUtility.inputSQLSanitizer(searchTerm);
		return ResourceUtility.respondAsAdmin(request, "search for people to add to group " + group,
				AdminSecurityGroupUtils::getInstance, (user, adminGroupUtils) -> {
					String id = ValueUtils.requireNonBlank(group, GROUP_ID_REQUIRED);
					if (!MicrosoftGraphUserLookup.useDirectory(msGraphLookup)) {
						return adminGroupUtils.getNonGroupMembers(id, term, limit, offset);
					}
					// search the directory, leaving out everyone already in the group
					return MsGraphUtility.getGroupUsers(request, user, id,
							adminGroupUtils.getGroupMembers(id, null, -1, -1), term, limit, offset);
				});
	}

	/**
	 * Adds a member to a custom group. A person picked from the Microsoft directory
	 * who is not in the security database yet is added to it, with the details the
	 * directory holds for them.
	 *
	 * @param request the request, whose session holds the admin, with the
	 *                parameters {@code groupId}, {@code userId}, {@code type} (the
	 *                person's login type) and {@code endDate} (optional, when the
	 *                membership ends, an ISO date and time with a zone; missing or
	 *                blank, it never ends)
	 * @return 200 when the member is added, 400 with the reason when they cannot
	 *         be, and 403 for a user who is not an admin
	 */
	@POST
	@Produces("application/json")
	@Path("/addGroupMember")
	public Response addGroupMember(@Context HttpServletRequest request) {
		String groupId = WebUtility.inputSQLSanitizer(request.getParameter("groupId"));
		String userId = WebUtility.inputSQLSanitizer(request.getParameter("userId"));
		String userLoginType = WebUtility.inputSQLSanitizer(request.getParameter("type"));
		String endDate = ResourceUtility.readEndDate(request.getParameter("endDate"));
		return ResourceUtility.respondAsAdmin(request, "add user " + userId + " to group " + groupId,
				AdminSecurityGroupUtils::getInstance, (user, adminGroupUtils) -> {
					SecurityGroupManagerUtils.addUserToGroup(adminGroupUtils, user,
							ValueUtils.requireNonBlank(groupId, GROUP_ID_PARAM_REQUIRED),
							ValueUtils.requireNonBlank(userId, USER_ID_PARAM_REQUIRED),
							ValueUtils.requireNonBlank(userLoginType, USER_TYPE_PARAM_REQUIRED), endDate);
					return true;
				});
	}

	/**
	 * Changes when a member's place in a custom group ends.
	 *
	 * @param request the request, whose session holds the admin, with the
	 *                parameters {@code groupId}, {@code userId}, {@code type} (the
	 *                person's login type) and {@code endDate} (required, an ISO
	 *                date and time with a zone, or blank for a membership that
	 *                never ends)
	 * @return 200 when the end date is changed, 400 with the reason when it cannot
	 *         be, and 403 for a user who is not an admin
	 */
	@POST
	@Produces("application/json")
	@Path("/editGroupMember")
	public Response editGroupMember(@Context HttpServletRequest request) {
		String groupId = WebUtility.inputSQLSanitizer(request.getParameter("groupId"));
		String userId = WebUtility.inputSQLSanitizer(request.getParameter("userId"));
		String userLoginType = WebUtility.inputSQLSanitizer(request.getParameter("type"));
		String endDate = ResourceUtility.readEndDateOrRemoval(request.getParameter("endDate"));
		return ResourceUtility.respondAsAdmin(request, "change the end date of user " + userId + " in group " + groupId,
				AdminSecurityGroupUtils::getInstance, (user, adminGroupUtils) -> {
					SecurityGroupManagerUtils.editGroupMemberEndDate(adminGroupUtils, user,
							ValueUtils.requireNonBlank(groupId, GROUP_ID_PARAM_REQUIRED),
							ValueUtils.requireNonBlank(userId, USER_ID_PARAM_REQUIRED),
							ValueUtils.requireNonBlank(userLoginType, USER_TYPE_PARAM_REQUIRED), endDate);
					return true;
				});
	}

	@POST
	@Produces("application/json")
	@Path("/deleteGroupMember")
	public Response deleteGroupMember(@Context HttpServletRequest request) {
		String groupId = WebUtility.inputSQLSanitizer(request.getParameter("groupId"));
		String userId = WebUtility.inputSQLSanitizer(request.getParameter("userId"));
		String userLoginType = WebUtility.inputSQLSanitizer(request.getParameter("type"));
		return ResourceUtility.respondAsAdmin(request, "remove user " + userId + " from group " + groupId,
				AdminSecurityGroupUtils::getInstance, (user, adminGroupUtils) -> {
					SecurityGroupManagerUtils.removeUserFromGroup(adminGroupUtils,
							ValueUtils.requireNonBlank(groupId, GROUP_ID_PARAM_REQUIRED),
							ValueUtils.requireNonBlank(userId, USER_ID_PARAM_REQUIRED),
							ValueUtils.requireNonBlank(userLoginType, USER_TYPE_PARAM_REQUIRED));
					return true;
				});
	}

	/*
	 * Group Managers For Custom Groups
	 */

	@GET
	@Path("/getGroupManagers")
	@Produces("application/json")
	public Response getGroupManagers(@Context HttpServletRequest request, @QueryParam("groupId") String groupId) {
		String group = WebUtility.inputSQLSanitizer(groupId);
		return ResourceUtility.respondAsAdmin(request, "list the managers of group " + group,
				AdminSecurityGroupUtils::getInstance, (user, adminGroupUtils) -> SecurityGroupManagerUtils
						.getGroupManagers(adminGroupUtils, ValueUtils.requireNonBlank(group, GROUP_ID_REQUIRED)));
	}

	/**
	 * Makes someone a manager of a custom group. A person picked from the Microsoft
	 * directory who is not in the security database yet is added to it, with the
	 * details the directory holds for them.
	 */
	@POST
	@Produces("application/json")
	@Path("/addGroupManager")
	public Response addGroupManager(@Context HttpServletRequest request) {
		String groupId = WebUtility.inputSQLSanitizer(request.getParameter("groupId"));
		String userId = WebUtility.inputSQLSanitizer(request.getParameter("userId"));
		String userLoginType = WebUtility.inputSQLSanitizer(request.getParameter("type"));
		return ResourceUtility.respondAsAdmin(request, "make user " + userId + " a manager of group " + groupId,
				AdminSecurityGroupUtils::getInstance, (user, adminGroupUtils) -> {
					SecurityGroupManagerUtils.addGroupManager(adminGroupUtils, user,
							ValueUtils.requireNonBlank(groupId, GROUP_ID_PARAM_REQUIRED),
							ValueUtils.requireNonBlank(userId, USER_ID_PARAM_REQUIRED),
							ValueUtils.requireNonBlank(userLoginType, USER_TYPE_PARAM_REQUIRED));
					return true;
				});
	}

	@POST
	@Produces("application/json")
	@Path("/removeGroupManager")
	public Response removeGroupManager(@Context HttpServletRequest request) {
		String groupId = WebUtility.inputSQLSanitizer(request.getParameter("groupId"));
		String userId = WebUtility.inputSQLSanitizer(request.getParameter("userId"));
		String userLoginType = WebUtility.inputSQLSanitizer(request.getParameter("type"));
		return ResourceUtility.respondAsAdmin(request, "remove user " + userId + " as a manager of group " + groupId,
				AdminSecurityGroupUtils::getInstance, (user, adminGroupUtils) -> {
					SecurityGroupManagerUtils.removeGroupManager(adminGroupUtils,
							ValueUtils.requireNonBlank(groupId, GROUP_ID_PARAM_REQUIRED),
							ValueUtils.requireNonBlank(userId, USER_ID_PARAM_REQUIRED),
							ValueUtils.requireNonBlank(userLoginType, USER_TYPE_PARAM_REQUIRED));
					return true;
				});
	}

	///////////////////////////////////////////////////////////////

	/*
	 * Group Project Permissions
	 */

	@POST
	@Produces("application/json")
	@Path("/addGroupProjectPermission")
	public Response addGroupProjectPermission(@Context HttpServletRequest request) {
		String groupId = WebUtility.inputSQLSanitizer(request.getParameter("groupId"));
		String projectId = WebUtility.inputSQLSanitizer(request.getParameter("projectId"));
		String permission = WebUtility.inputSQLSanitizer(request.getParameter("permission"));
		String groupType = AuthProvider.getProviderLabel(WebUtility.inputSQLSanitizer(request.getParameter("type")));
		String endDate = ResourceUtility.readEndDate(request.getParameter("endDate"));
		return ResourceUtility.respondAsAdmin(request, "give group " + groupId + " access to project " + projectId,
				AdminSecurityGroupUtils::getInstance, (user, adminGroupUtils) -> {
					String id = ValueUtils.requireNonBlank(groupId, GROUP_ID_PARAM_REQUIRED);
					String project = ValueUtils.requireNonBlank(projectId,
							"The project id ('projectId') cannot be null or empty");
					int level = parseValidLevelId(permission);
					adminGroupUtils.addGroupProjectPermission(user, id, groupType, project, level, endDate);
					return true;
				});
	}

	/**
	 * Changes the access a group has to a project, for an admin.
	 *
	 * @param request the request, whose session holds the admin, with the
	 *                parameters {@code groupId}, {@code type} (the group's type),
	 *                {@code projectId}, {@code permission} (optional, 1 for owner,
	 *                2 for editor or 3 for read only; missing or blank keeps the
	 *                level the group has, and without {@code endDate} it must be
	 *                another level) and {@code endDate} (optional, an ISO date and
	 *                time with a zone; missing keeps the end date the group has,
	 *                and blank removes it, so the access never ends)
	 * @return 200 when the access is changed, 400 with the reason when it cannot
	 *         be, and 403 for a user who is not an admin
	 */
	@POST
	@Produces("application/json")
	@Path("/editGroupProjectPermission")
	public Response editGroupProjectPermission(@Context HttpServletRequest request) {
		String groupId = WebUtility.inputSQLSanitizer(request.getParameter("groupId"));
		String projectId = WebUtility.inputSQLSanitizer(request.getParameter("projectId"));
		String permission = WebUtility.inputSQLSanitizer(request.getParameter("permission"));
		String groupType = AuthProvider.getProviderLabel(WebUtility.inputSQLSanitizer(request.getParameter("type")));
		String endDate = ResourceUtility.readEndDateOrRemoval(request.getParameter("endDate"));
		return ResourceUtility.respondAsAdmin(request,
				"change the access group " + groupId + " has to project " + projectId,
				AdminSecurityGroupUtils::getInstance, (user, adminGroupUtils) -> {
					String id = ValueUtils.requireNonBlank(groupId, GROUP_ID_PARAM_REQUIRED);
					String project = ValueUtils.requireNonBlank(projectId,
							"The project id ('projectId') cannot be null or empty");
					Integer level = ValueUtils.isBlank(permission) ? null : parseValidLevelId(permission);
					adminGroupUtils.editGroupProjectPermission(user, id, groupType, project, level, endDate);
					return true;
				});
	}

	@POST
	@Produces("application/json")
	@Path("/removeGroupProjectPermission")
	public Response removeGroupProjectPermission(@Context HttpServletRequest request) {
		String groupId = WebUtility.inputSQLSanitizer(request.getParameter("groupId"));
		String projectId = WebUtility.inputSQLSanitizer(request.getParameter("projectId"));
		String groupType = AuthProvider.getProviderLabel(WebUtility.inputSQLSanitizer(request.getParameter("type")));
		return ResourceUtility.respondAsAdmin(request,
				"take away the access group " + groupId + " has to project " + projectId,
				AdminSecurityGroupUtils::getInstance, (user, adminGroupUtils) -> {
					String id = ValueUtils.requireNonBlank(groupId, GROUP_ID_PARAM_REQUIRED);
					String project = ValueUtils.requireNonBlank(projectId,
							"The project id ('projectId') cannot be null or empty");
					adminGroupUtils.removeGroupProjectPermission(user, id, groupType, project);
					return true;
				});
	}

	@GET
	@Path("/getProjectsForGroup")
	@Produces("application/json")
	public Response getProjectsForGroup(@Context HttpServletRequest request, @QueryParam("groupId") String groupId,
			@QueryParam("groupType") String groupType, @QueryParam("searchTerm") String searchTerm,
			@QueryParam("limit") long limit, @QueryParam("offset") long offset,
			@QueryParam("projectTypes") List<String> projectTypes) {
		String group = WebUtility.inputSQLSanitizer(groupId);
		String type = AuthProvider.getProviderLabel(WebUtility.inputSQLSanitizer(groupType));
		String term = WebUtility.inputSQLSanitizer(searchTerm);
		List<String> types = WebUtility.inputSanitizer(projectTypes);
		return ResourceUtility
				.respondAsAdmin(request, "list the projects of group " + group, AdminSecurityGroupUtils::getInstance,
						(user, adminGroupUtils) -> adminGroupUtils.getProjectsForGroup(
								ValueUtils.requireNonBlank(group, GROUP_ID_REQUIRED), type, term, limit, offset,
								types));
	}

	@GET
	@Path("/getNumProjectsForGroup")
	@Produces("application/json")
	public Response getNumProjectsForGroup(@Context HttpServletRequest request, @QueryParam("groupId") String groupId,
			@QueryParam("groupType") String groupType, @QueryParam("searchTerm") String searchTerm,
			@QueryParam("projectTypes") List<String> projectTypes) {
		String group = WebUtility.inputSQLSanitizer(groupId);
		String type = AuthProvider.getProviderLabel(WebUtility.inputSQLSanitizer(groupType));
		String term = WebUtility.inputSQLSanitizer(searchTerm);
		List<String> types = WebUtility.inputSanitizer(projectTypes);
		return ResourceUtility.respondAsAdmin(request, "count the projects of group " + group,
				AdminSecurityGroupUtils::getInstance, (user, adminGroupUtils) -> adminGroupUtils.getNumProjectsForGroup(
						ValueUtils.requireNonBlank(group, GROUP_ID_REQUIRED), type, term, types));
	}

	@GET
	@Path("/getAvailableProjectsForGroup")
	@Produces("application/json")
	public Response getAvailableProjectsForGroup(@Context HttpServletRequest request,
			@QueryParam("groupId") String groupId, @QueryParam("groupType") String groupType,
			@QueryParam("searchTerm") String searchTerm, @QueryParam("limit") long limit,
			@QueryParam("offset") long offset, @QueryParam("projectTypes") List<String> projectTypes) {
		String group = WebUtility.inputSQLSanitizer(groupId);
		String type = AuthProvider.getProviderLabel(WebUtility.inputSQLSanitizer(groupType));
		String term = WebUtility.inputSQLSanitizer(searchTerm);
		List<String> types = WebUtility.inputSanitizer(projectTypes);
		return ResourceUtility
				.respondAsAdmin(request, "list the projects group " + group + " can be given",
						AdminSecurityGroupUtils::getInstance,
						(user, adminGroupUtils) -> adminGroupUtils.getAvailableProjectsForGroup(
								ValueUtils.requireNonBlank(group, GROUP_ID_REQUIRED), type, term, limit, offset,
								types));
	}

	///////////////////////////////////////////////////////////////

	/*
	 * Group Engine Permissions
	 */

	/**
	 * Gives a group access to an engine. On a model, {@code usageLimit} (JSON,
	 * empty for no limit defined) is the team limit, with shared and each-member
	 * rules.
	 */
	@POST
	@Produces("application/json")
	@Path("/addGroupEnginePermission")
	public Response addGroupEnginePermission(@Context HttpServletRequest request) {
		String groupId = WebUtility.inputSQLSanitizer(request.getParameter("groupId"));
		String engineId = WebUtility.inputSQLSanitizer(request.getParameter("engineId"));
		String permission = WebUtility.inputSQLSanitizer(request.getParameter("permission"));
		String groupType = AuthProvider.getProviderLabel(WebUtility.inputSQLSanitizer(request.getParameter("type")));
		String endDate = ResourceUtility.readEndDate(request.getParameter("endDate"));
		boolean usageLimitSent = request.getParameterMap().containsKey(USAGE_LIMIT);
		String usageLimit = request.getParameter(USAGE_LIMIT);
		return ResourceUtility.respondAsAdmin(request, "give group " + groupId + " access to engine " + engineId,
				AdminSecurityGroupUtils::getInstance, (user, adminGroupUtils) -> {
					String id = ValueUtils.requireNonBlank(groupId, GROUP_ID_PARAM_REQUIRED);
					String engine = ValueUtils.requireNonBlank(engineId,
							"The engine id ('engineId') cannot be null or empty");
					int level = parseValidLevelId(permission);
					if (usageLimitSent) {
						adminGroupUtils.addGroupEnginePermission(user, id, groupType, engine, level, endDate,
								SecurityModelUsageLimitUtils.readJson(usageLimit));
					} else {
						adminGroupUtils.addGroupEnginePermission(user, id, groupType, engine, level, endDate);
					}
					return true;
				});
	}

	/**
	 * Changes the access a group has to an engine, for an admin.
	 *
	 * @param request the request, whose session holds the admin, with the
	 *                parameters {@code groupId}, {@code type} (the group's type),
	 *                {@code engineId}, {@code permission} (optional, 1 for owner, 2
	 *                for editor or 3 for read only; missing or blank keeps the
	 *                level the group has, and without {@code endDate} it must be
	 *                another level) and {@code endDate} (optional, an ISO date and
	 *                time with a zone; missing keeps the end date the group has,
	 *                and blank removes it, so the access never ends)
	 * @return 200 when the access is changed, 400 with the reason when it cannot
	 *         be, and 403 for a user who is not an admin
	 */
	@POST
	@Produces("application/json")
	@Path("/editGroupEnginePermission")
	public Response editGroupEnginePermission(@Context HttpServletRequest request) {
		String groupId = WebUtility.inputSQLSanitizer(request.getParameter("groupId"));
		String engineId = WebUtility.inputSQLSanitizer(request.getParameter("engineId"));
		String permission = WebUtility.inputSQLSanitizer(request.getParameter("permission"));
		String groupType = AuthProvider.getProviderLabel(WebUtility.inputSQLSanitizer(request.getParameter("type")));
		String endDate = ResourceUtility.readEndDateOrRemoval(request.getParameter("endDate"));
		return ResourceUtility.respondAsAdmin(request,
				"change the access group " + groupId + " has to engine " + engineId,
				AdminSecurityGroupUtils::getInstance, (user, adminGroupUtils) -> {
					String id = ValueUtils.requireNonBlank(groupId, GROUP_ID_PARAM_REQUIRED);
					String engine = ValueUtils.requireNonBlank(engineId,
							"The engine id ('engineId') cannot be null or empty");
					Integer level = ValueUtils.isBlank(permission) ? null : parseValidLevelId(permission);
					adminGroupUtils.editGroupEnginePermission(user, id, groupType, engine, level, endDate);
					return true;
				});
	}

	@POST
	@Produces("application/json")
	@Path("/removeGroupEnginePermission")
	public Response removeGroupEnginePermission(@Context HttpServletRequest request) {
		String groupId = WebUtility.inputSQLSanitizer(request.getParameter("groupId"));
		String engineId = WebUtility.inputSQLSanitizer(request.getParameter("engineId"));
		String groupType = AuthProvider.getProviderLabel(WebUtility.inputSQLSanitizer(request.getParameter("type")));
		return ResourceUtility.respondAsAdmin(request,
				"take away the access group " + groupId + " has to engine " + engineId,
				AdminSecurityGroupUtils::getInstance, (user, adminGroupUtils) -> {
					String id = ValueUtils.requireNonBlank(groupId, GROUP_ID_PARAM_REQUIRED);
					String engine = ValueUtils.requireNonBlank(engineId,
							"The engine id ('engineId') cannot be null or empty");
					adminGroupUtils.removeGroupEnginePermission(user, id, groupType, engine);
					return true;
				});
	}

	@GET
	@Path("/getEnginesForGroup")
	@Produces("application/json")
	public Response getEnginesForGroup(@Context HttpServletRequest request, @QueryParam("groupId") String groupId,
			@QueryParam("groupType") String groupType, @QueryParam("searchTerm") String searchTerm,
			@QueryParam("limit") long limit, @QueryParam("offset") long offset) {
		String group = WebUtility.inputSQLSanitizer(groupId);
		String type = AuthProvider.getProviderLabel(WebUtility.inputSQLSanitizer(groupType));
		String term = WebUtility.inputSQLSanitizer(searchTerm);
		return ResourceUtility.respondAsAdmin(request, "list the engines of group " + group,
				AdminSecurityGroupUtils::getInstance, (user, adminGroupUtils) -> adminGroupUtils.getEnginesForGroup(
						ValueUtils.requireNonBlank(group, GROUP_ID_REQUIRED), type, term, limit, offset));
	}

	@GET
	@Path("/getNumEnginesForGroup")
	@Produces("application/json")
	public Response getNumEnginesForGroup(@Context HttpServletRequest request, @QueryParam("groupId") String groupId,
			@QueryParam("groupType") String groupType, @QueryParam("searchTerm") String searchTerm) {
		String group = WebUtility.inputSQLSanitizer(groupId);
		String type = AuthProvider.getProviderLabel(WebUtility.inputSQLSanitizer(groupType));
		String term = WebUtility.inputSQLSanitizer(searchTerm);
		return ResourceUtility.respondAsAdmin(request, "count the engines of group " + group,
				AdminSecurityGroupUtils::getInstance, (user, adminGroupUtils) -> adminGroupUtils
						.getNumEnginesForGroup(ValueUtils.requireNonBlank(group, GROUP_ID_REQUIRED), type, term));
	}

	@GET
	@Path("/getAvailableEnginesForGroup")
	@Produces("application/json")
	public Response getAvailableEnginesForGroup(@Context HttpServletRequest request,
			@QueryParam("groupId") String groupId, @QueryParam("groupType") String groupType,
			@QueryParam("searchTerm") String searchTerm, @QueryParam("limit") long limit,
			@QueryParam("offset") long offset) {
		String group = WebUtility.inputSQLSanitizer(groupId);
		String type = AuthProvider.getProviderLabel(WebUtility.inputSQLSanitizer(groupType));
		String term = WebUtility.inputSQLSanitizer(searchTerm);
		return ResourceUtility.respondAsAdmin(request, "list the engines group " + group + " can be given",
				AdminSecurityGroupUtils::getInstance,
				(user, adminGroupUtils) -> adminGroupUtils.getAvailableEnginesForGroup(
						ValueUtils.requireNonBlank(group, GROUP_ID_REQUIRED), type, term, limit, offset));
	}

	///////////////////////////////////////////////////////////////

	/**
	 * Parses a {@code permission} parameter as the id of a level, 1 owner, 2 editor
	 * or 3 read only, and checks that it is one of them.
	 *
	 * @param permission the sanitized parameter
	 * @return the level's id
	 * @throws IllegalArgumentException when it is missing or is not 1, 2 or 3
	 */
	private static int parseValidLevelId(String permission) {
		String value = ValueUtils.requireNonBlank(permission,
				"The permission integer value ('permission') cannot be null or empty");
		int level;
		try {
			level = Integer.parseInt(value.trim());
		} catch (NumberFormatException e) {
			throw new IllegalArgumentException("Must pass a valid integer value. Received value = " + value);
		}
		return AccessPermissionEnum.requireValidLevelId(level);
	}
}
