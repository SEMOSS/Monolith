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

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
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
import prerna.auth.AccessToken;
import prerna.auth.User;
import prerna.auth.utils.SecurityAdminUtils;
import prerna.engine.impl.InsightAdministrator;
import prerna.project.api.IProject;
import prerna.semoss.web.services.local.ResourceUtility;
import prerna.util.Constants;
import prerna.util.Utility;
import prerna.web.services.util.WebUtility;

@Path("/auth/admin/insight")
@PermitAll
public class AdminInsightAuthorizationResource extends AbstractAdminResource {

	private static final Logger classLogger = LogManager.getLogger(AdminInsightAuthorizationResource.class);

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
			@QueryParam("searchTerm") String searchTerm, @QueryParam("limit") long limit,
			@QueryParam("offset") long offset) {
		projectId = WebUtility.inputSQLSanitizer(projectId);
		searchTerm = WebUtility.inputSQLSanitizer(searchTerm);

		SecurityAdminUtils adminUtils = null;
		User user = null;
		try {
			user = ResourceUtility.getUser(request);
			adminUtils = performAdminCheck(request, user);
		} catch (IllegalAccessException e) {
			classLogger.warn("User is trying to see all the insights when not an admin");
			classLogger.error("Failed to retrieve insights.", e);
			Map<String, String> errorMap = new HashMap<String, String>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 401);
		}

		List<String> projectFilter = null;
		if (projectId != null && !(projectId = projectId.trim()).isEmpty()) {
			projectFilter = new ArrayList<>();
			projectFilter.add(projectId);
		}

		List<Map<String, Object>> ret = adminUtils.getAllUserInsights(user, projectFilter, searchTerm, limit, offset);
		return WebUtility.getResponse(ret, 200);
	}

	/**
	 * Get the insights for the project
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
		projectId = WebUtility.inputSQLSanitizer(projectId);
		searchTerm = WebUtility.inputSQLSanitizer(searchTerm);

		SecurityAdminUtils adminUtils = null;
		User user = null;
		try {
			user = ResourceUtility.getUser(request);
			adminUtils = performAdminCheck(request, user);
		} catch (IllegalAccessException e) {
			classLogger.warn("User is trying to see all the insight for project {} when not an admin", projectId);
			classLogger.error("Failed to retrieve project insights.", e);
			Map<String, String> errorMap = new HashMap<String, String>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 401);
		}

		List<Map<String, Object>> ret = adminUtils.getProjectInsights(projectId);
		return WebUtility.getResponse(ret, 200);
	}

	/**
	 * Get the project users and their permissions
	 * 
	 * The person is {@code userId}, with their login type as {@code userType}; with
	 * no type, the grants of every login of the id are read.
	 *
	 * @param request
	 * @param form
	 * @return
	 */
	@POST
	@Produces("application/json")
	@Path("getAllProjectInsightUsers")
	public Response getAllProjectInsightUsers(@Context HttpServletRequest request,
			MultivaluedMap<String, String> form) {
		String projectId = WebUtility.inputSQLSanitizer(form.getFirst("projectId"));
		String userId = WebUtility.inputSQLSanitizer(form.getFirst("userId"));
		String userType = ResourceUtility.readLoginType(form.getFirst("userType"));

		SecurityAdminUtils adminUtils = null;
		User user = null;
		try {
			user = ResourceUtility.getUser(request);
			adminUtils = performAdminCheck(request, user);
		} catch (IllegalAccessException e) {
			classLogger.warn("User is trying to see all the user insight access for project {} when not an admin",
					projectId);
			classLogger.error("Failed to retrieve all project insight users.", e);
			Map<String, String> errorMap = new HashMap<String, String>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 401);
		}

		return WebUtility.getResponse(adminUtils.getAllUserInsightAccess(projectId, userId, userType), 200);
	}

	/**
	 * Get the user insight permissions for a given insight
	 * 
	 * @param request
	 * @param form
	 * @return
	 */
	@POST
	@Produces("application/json")
	@Path("deleteProjectInsights")
	public Response deleteProjectInsights(@Context HttpServletRequest request, MultivaluedMap<String, String> form) {
		SecurityAdminUtils adminUtils = null;
		User user = null;

		String projectId = WebUtility.inputSQLSanitizer(form.getFirst("projectId"));
		Gson gson = new Gson();
		List<String> insightIds = gson.fromJson(form.getFirst("insightId"), List.class);
		insightIds = WebUtility.inputSQLSanitizer(insightIds);

		try {
			user = ResourceUtility.getUser(request);
			adminUtils = performAdminCheck(request, user);
		} catch (IllegalAccessException e) {
			classLogger.warn("User is trying to delete insight from projectId {} when not an admin", projectId);
			classLogger.error("Failed to delete project insights.", e);
			Map<String, String> errorMap = new HashMap<String, String>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 401);
		}

		try {
			adminUtils.deleteProjectInsights(projectId, insightIds);
		} catch (Exception e) {
			classLogger.error("Failed to delete project insights.", e);
			Map<String, String> errorMap = new HashMap<String, String>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 401);
		}

		Map<String, Object> ret = new HashMap<String, Object>();
		ret.put("success", true);
		return WebUtility.getResponse(ret, 200);
	}

	/**
	 * Get the user insight permissions for a given insight
	 * 
	 * @param request
	 * @param projectId
	 * @param insightId
	 * @param userId
	 * @param permission
	 * @param limit
	 * @param offset
	 * @return
	 */
	@GET
	@Produces("application/json")
	@Path("getInsightUsers")
	public Response getInsightUsers(@Context HttpServletRequest request, @QueryParam("projectId") String projectId,
			@QueryParam("insightId") String insightId, @QueryParam("userId") String userId,
			@QueryParam("permission") String permission, @QueryParam("limit") long limit,
			@QueryParam("offset") long offset) {
		projectId = WebUtility.inputSQLSanitizer(projectId);
		userId = WebUtility.inputSQLSanitizer(userId);
		insightId = WebUtility.inputSQLSanitizer(insightId);
		permission = WebUtility.inputSQLSanitizer(permission);

		SecurityAdminUtils adminUtils = null;
		User user = null;
		try {
			user = ResourceUtility.getUser(request);
			adminUtils = performAdminCheck(request, user);
		} catch (IllegalAccessException e) {
			classLogger.warn(
					"User is trying to get all users who have access to insight {} in project {} when not an admin",
					insightId, projectId);
			classLogger.error("Failed to retrieve insight users.", e);
			Map<String, String> errorMap = new HashMap<String, String>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 401);
		}

		Map<String, Object> ret = new HashMap<String, Object>();
		List<Map<String, Object>> members = adminUtils.getInsightUsers(projectId, insightId, userId, permission, limit,
				offset);
		long totalMembers = adminUtils.getInsightUsersCount(projectId, insightId, userId, permission);
		ret.put("totalMembers", totalMembers);
		ret.put("members", members);

		return WebUtility.getResponse(ret, 200);
	}

	/**
	 * Gives a person access to an insight, for an admin.
	 *
	 * @param request the request, whose session holds the admin
	 * @param form    {@code projectId}, {@code insightId}, {@code id} (the person),
	 *                {@code type} (their login type; with none, the id's sole login
	 *                is used), {@code permission} (OWNER, EDIT or READ_ONLY) and
	 *                {@code endDate} (optional, an ISO date and time with a zone;
	 *                missing or blank, the access never ends)
	 * @return 200 when the access is given, 400 with the reason when it cannot be,
	 *         and 401 for a user who is not an admin
	 */
	@POST
	@Produces("application/json")
	@Path("addInsightUserPermission")
	public Response addInsightUserPermission(@Context HttpServletRequest request, MultivaluedMap<String, String> form) {
		SecurityAdminUtils adminUtils = null;
		User user = null;

		String newUserId = WebUtility.inputSQLSanitizer(form.getFirst("id"));
		String newUserType = ResourceUtility.readLoginType(form.getFirst("type"));
		String projectId = WebUtility.inputSQLSanitizer(form.getFirst("projectId"));
		String insightId = WebUtility.inputSQLSanitizer(form.getFirst("insightId"));
		String permission = WebUtility.inputSQLSanitizer(form.getFirst("permission"));
		String endDate = ResourceUtility.readEndDate(form.getFirst("endDate"));

		try {
			user = ResourceUtility.getUser(request);
			adminUtils = performAdminCheck(request, user);
		} catch (IllegalAccessException e) {
			classLogger.warn("User is trying to add user {} to insight {} in project {} when not an admin", newUserId,
					insightId, projectId);
			classLogger.error("Failed to add insight user permission.", e);
			Map<String, String> errorMap = new HashMap<String, String>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 401);
		}

		try {
			String level = AccessPermissionEnum.requireValidLevelName(permission);
			adminUtils.addInsightUser(newUserId, newUserType, projectId, insightId, level, user, endDate);
		} catch (Exception e) {
			classLogger.error("Failed to add insight user permission.", e);
			Map<String, String> errorMap = new HashMap<String, String>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 400);
		}

		// log the operation
		classLogger.info("User has added user {} to insight {} in project {} with permission {}", newUserId, insightId,
				projectId, permission);

		Map<String, Object> ret = new HashMap<String, Object>();
		ret.put("success", true);
		return WebUtility.getResponse(ret, 200);
	}

	/**
	 * Gives a person one level on every insight of a project, for an admin.
	 *
	 * @param request the request, whose session holds the admin
	 * @param form    {@code projectId}, {@code userId} (the person),
	 *                {@code userType} (their login type; with none, the id's sole
	 *                login is used), {@code permission} (OWNER, EDIT or READ_ONLY)
	 *                and {@code endDate} (optional, an ISO date and time with a
	 *                zone; missing or blank, the insights the person has access to
	 *                keep their end date and the others are given with no end date)
	 * @return 200 when the access is given, 400 with the reason when it cannot be,
	 *         and 401 for a user who is not an admin
	 */
	@POST
	@Produces("application/json")
	@Path("/grantAllProjectInsights")
	public Response grantAllProjectInsights(@Context HttpServletRequest request, MultivaluedMap<String, String> form) {
		SecurityAdminUtils adminUtils = null;
		User user = null;
		String projectId = WebUtility.inputSQLSanitizer(form.getFirst("projectId"));
		String userId = WebUtility.inputSQLSanitizer(form.getFirst("userId"));
		String userType = ResourceUtility.readLoginType(form.getFirst("userType"));
		String permission = WebUtility.inputSQLSanitizer(form.getFirst("permission"));
		String endDate = ResourceUtility.readEndDate(form.getFirst("endDate"));
		try {
			user = ResourceUtility.getUser(request);
			adminUtils = performAdminCheck(request, user);
		} catch (IllegalAccessException e) {
			classLogger.warn("User is trying to pull the projects that user {} has access to when not an admin",
					userId);
			classLogger.error("Failed to grant all project insights.", e);
			Map<String, String> errorMap = new HashMap<String, String>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 401);
		}

		try {
			adminUtils.grantAllProjectInsights(projectId, userId, userType,
					AccessPermissionEnum.requireValidLevelName(permission), user, endDate);
		} catch (Exception e) {
			classLogger.error("Failed to grant all project insights.", e);
			Map<String, String> errorMap = new HashMap<String, String>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 400);
		}

		// log the operation
		classLogger.info("User has granted all projects to {} with permission {}", userId, permission);

		Map<String, Object> ret = new HashMap<String, Object>();
		ret.put("success", true);
		return WebUtility.getResponse(ret, 200);
	}

	/**
	 * Gives everyone who has no access to an insight one level on it, for an admin.
	 *
	 * @param request the request, whose session holds the admin
	 * @param form    {@code projectId}, {@code insightId}, {@code permission}
	 *                (OWNER, EDIT or READ_ONLY) and {@code endDate} (optional, an
	 *                ISO date and time with a zone; missing or blank, the access
	 *                never ends)
	 * @return 200 when the access is given, 400 with the reason when it cannot be,
	 *         and 401 for a user who is not an admin
	 */
	@POST
	@Produces("application/json")
	@Path("/grantNewUsersInsightAccess")
	public Response grantNewUsersInsightAccess(@Context HttpServletRequest request,
			MultivaluedMap<String, String> form) {
		SecurityAdminUtils adminUtils = null;
		User user = null;
		String projectId = WebUtility.inputSQLSanitizer(form.getFirst("projectId"));
		String insightId = WebUtility.inputSQLSanitizer(form.getFirst("insightId"));
		String permission = WebUtility.inputSQLSanitizer(form.getFirst("permission"));
		String endDate = ResourceUtility.readEndDate(form.getFirst("endDate"));
		try {
			user = ResourceUtility.getUser(request);
			adminUtils = performAdminCheck(request, user);
		} catch (IllegalAccessException e) {
			classLogger.warn("User is trying to grant new users insight access when not an admin");
			classLogger.error("Failed to grant new users insight access.", e);
			Map<String, String> errorMap = new HashMap<String, String>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 401);
		}

		try {
			String level = AccessPermissionEnum.requireValidLevelName(permission);
			adminUtils.grantNewUsersInsightAccess(projectId, insightId, level, user, endDate);
		} catch (Exception e) {
			classLogger.error("Failed to grant new users insight access.", e);
			Map<String, String> errorMap = new HashMap<String, String>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 400);
		}

		// log the operation
		classLogger.info("User has granted new users with permission {}", permission);

		Map<String, Object> ret = new HashMap<String, Object>();
		ret.put("success", true);
		return WebUtility.getResponse(ret, 200);
	}

	/**
	 * Gives everyone one level on an insight, for an admin: people with no access
	 * get it, and people with access change to it.
	 *
	 * @param request the request, whose session holds the admin
	 * @param form    {@code projectId}, {@code insightId}, {@code permission}
	 *                (OWNER, EDIT or READ_ONLY) and {@code endDate} (optional, an
	 *                ISO date and time with a zone; missing or blank, the people
	 *                with access keep the end date they have and the others get
	 *                access that never ends)
	 * @return 200 when the access is given, 400 with the reason when it cannot be,
	 *         and 401 for a user who is not an admin
	 */
	@POST
	@Produces("application/json")
	@Path("addAllUsers")
	public Response addAllUsers(@Context HttpServletRequest request, MultivaluedMap<String, String> form) {
		SecurityAdminUtils adminUtils = null;
		User user = null;
		String projectId = WebUtility.inputSQLSanitizer(form.getFirst("projectId"));
		String insightId = WebUtility.inputSQLSanitizer(form.getFirst("insightId"));
		String permission = WebUtility.inputSQLSanitizer(form.getFirst("permission"));
		String endDate = ResourceUtility.readEndDate(form.getFirst("endDate"));

		try {
			user = ResourceUtility.getUser(request);
			adminUtils = performAdminCheck(request, user);
		} catch (IllegalAccessException e) {
			classLogger.warn("User is trying to add all users to insight {} in project {} when not an admin", insightId,
					projectId);
			classLogger.error("Failed to add all users.", e);
			Map<String, String> errorMap = new HashMap<String, String>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 401);
		}

		try {
			String level = AccessPermissionEnum.requireValidLevelName(permission);
			adminUtils.addAllInsightUsers(projectId, insightId, level, user, endDate);
		} catch (Exception e) {
			classLogger.error("Failed to add all users.", e);
			Map<String, String> errorMap = new HashMap<String, String>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 400);
		}

		// log the operation
		classLogger.info("User has added all users to project {} with permission {}", projectId, permission);

		Map<String, Object> ret = new HashMap<String, Object>();
		ret.put("success", true);
		return WebUtility.getResponse(ret, 200);
	}

	/**
	 * Changes a person's access to an insight, for an admin.
	 *
	 * @param request the request, whose session holds the admin
	 * @param form    {@code projectId}, {@code insightId}, {@code id} (the person),
	 *                {@code type} (their login type; with none, the id's sole login
	 *                is used), {@code permission} (optional, OWNER, EDIT or
	 *                READ_ONLY; missing or blank keeps the level the person has)
	 *                and {@code endDate} (optional, an ISO date and time with a
	 *                zone; missing keeps the end date the person has, and blank
	 *                removes it, so the access never ends)
	 * @return 200 when the access is changed, 400 with the reason when it cannot
	 *         be, and 401 for a user who is not an admin
	 */
	@POST
	@Produces("application/json")
	@Path("editInsightUserPermission")
	public Response editInsightUserPermission(@Context HttpServletRequest request,
			MultivaluedMap<String, String> form) {
		SecurityAdminUtils adminUtils = null;
		User user = null;

		String existingUserId = WebUtility.inputSQLSanitizer(form.getFirst("id"));
		String existingUserType = ResourceUtility.readLoginType(form.getFirst("type"));
		String projectId = WebUtility.inputSQLSanitizer(form.getFirst("projectId"));
		String insightId = WebUtility.inputSQLSanitizer(form.getFirst("insightId"));
		String newPermission = WebUtility.inputSQLSanitizer(form.getFirst("permission"));
		String endDate = ResourceUtility.readEndDateOrRemoval(form.getFirst("endDate"));

		try {
			user = ResourceUtility.getUser(request);
			adminUtils = performAdminCheck(request, user);
		} catch (IllegalAccessException e) {
			classLogger.warn(
					"User is trying to edit user {} permissions for insight {} in project {} when not an admin",
					existingUserId, insightId, projectId);
			classLogger.error("Failed to update insight user permission.", e);
			Map<String, String> errorMap = new HashMap<String, String>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 401);
		}

		try {
			newPermission = AccessPermissionEnum.requireValidLevelNameIfPresent(newPermission);
			adminUtils.editInsightUserPermission(existingUserId, existingUserType, projectId, insightId, newPermission,
					user, endDate);
		} catch (Exception e) {
			classLogger.error("Failed to update insight user permission.", e);
			Map<String, String> errorMap = new HashMap<String, String>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 400);
		}

		// log the operation
		classLogger.info("User has edited the access of user {} to insight {} in project {}, with {}", existingUserId,
				insightId, projectId, newPermission == null ? "the level kept" : "level " + newPermission);

		Map<String, Object> ret = new HashMap<String, Object>();
		ret.put("success", true);
		return WebUtility.getResponse(ret, 200);
	}

	/**
	 * Changes many people's access to an insight, for an admin.
	 *
	 * @param request the request, whose session holds the admin
	 * @param form    {@code projectId}, {@code insightId}, {@code userpermissions},
	 *                a JSON list of rows with {@code userid}, {@code type} (the
	 *                person's login type) and {@code permission} (optional, OWNER,
	 *                EDIT or READ_ONLY; a row without it keeps the person's level),
	 *                and {@code endDate} (optional, for everyone in
	 *                {@code userpermissions}, an ISO date and time with a zone;
	 *                missing keeps the end date each person has, and blank removes
	 *                it, so the access never ends)
	 * @return 200 when the access is changed, 400 with the reason when it cannot
	 *         be, and 401 for a user who is not an admin
	 */
	@POST
	@Produces("application/json")
	@Path("editInsightUserPermissions")
	public Response editInsightUserPermissions(@Context HttpServletRequest request,
			MultivaluedMap<String, String> form) {
		User user = null;
		SecurityAdminUtils adminUtils = null;
		String projectId = WebUtility.inputSQLSanitizer(form.getFirst("projectId"));
		String insightId = WebUtility.inputSQLSanitizer(form.getFirst("insightId"));
		String endDate = ResourceUtility.readEndDateOrRemoval(form.getFirst("endDate"));
		try {
			user = ResourceUtility.getUser(request);
			adminUtils = performAdminCheck(request, user);
		} catch (IllegalAccessException e) {
			classLogger.error("Failed to update insight user permissions.", e);
			classLogger.warn("User is trying to edit user access permissions for insight {} when not an admin",
					insightId);
			Map<String, String> errorMap = new HashMap<String, String>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 401);
		}

		List<Map<String, String>> requests = new Gson().fromJson(form.getFirst("userpermissions"), List.class);
		try {
			AccessPermissionEnum.requireValidLevelNameOnEachRowIfPresent(requests);
			adminUtils.editInsightUserPermissions(projectId, insightId, requests, user, endDate);
		} catch (Exception e) {
			classLogger.error("Failed to update insight user permissions.", e);
			Map<String, String> errorMap = new HashMap<String, String>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 400);
		}

		// log the operation
		classLogger.info("User has edited user access permissions to insight {}", insightId);

		Map<String, Object> ret = new HashMap<String, Object>();
		ret.put("success", true);
		return WebUtility.getResponse(ret, 200);
	}

	/**
	 * Changes everyone with access to an insight to one level, for an admin.
	 *
	 * @param request the request, whose session holds the admin
	 * @param form    {@code projectId}, {@code insightId}, {@code permission}
	 *                (OWNER, EDIT or READ_ONLY) and {@code endDate} (optional, an
	 *                ISO date and time with a zone; missing or blank, each person
	 *                keeps the end date they have)
	 * @return 200 when the access is changed, 400 with the reason when it cannot
	 *         be, and 401 for a user who is not an admin
	 */
	@POST
	@Produces("application/json")
	@Path("updateInsightUserPermissions")
	public Response updateAppUserPermissions(@Context HttpServletRequest request, MultivaluedMap<String, String> form) {
		SecurityAdminUtils adminUtils = null;
		User user = null;
		String projectId = WebUtility.inputSQLSanitizer(form.getFirst("projectId"));
		String newPermission = WebUtility.inputSQLSanitizer(form.getFirst("permission"));
		String insightId = WebUtility.inputSQLSanitizer(form.getFirst("insightId"));
		String endDate = ResourceUtility.readEndDate(form.getFirst("endDate"));
		try {
			user = ResourceUtility.getUser(request);
			adminUtils = performAdminCheck(request, user);
		} catch (IllegalAccessException e) {
			classLogger.error("Failed to update app user permissions.", e);
			classLogger.warn("User is trying to edit user permissions for project {} when not an admin", projectId);
			Map<String, String> errorMap = new HashMap<String, String>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 401);
		}

		try {
			String level = AccessPermissionEnum.requireValidLevelName(newPermission);
			adminUtils.updateInsightUserPermissions(projectId, insightId, level, user, endDate);
		} catch (Exception e) {
			classLogger.error("Failed to update app user permissions.", e);
			Map<String, String> errorMap = new HashMap<String, String>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 400);
		}

		// log the operation
		classLogger.info("User has added all users to insight {} with level {}", insightId, newPermission);

		Map<String, Object> ret = new HashMap<String, Object>();
		ret.put("success", true);
		return WebUtility.getResponse(ret, 200);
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
		SecurityAdminUtils adminUtils = null;
		User user = null;

		String existingUserId = WebUtility.inputSQLSanitizer(form.getFirst("id"));
		String existingUserType = ResourceUtility.readLoginType(form.getFirst("type"));
		String projectId = WebUtility.inputSQLSanitizer(form.getFirst("projectId"));
		String insightId = WebUtility.inputSQLSanitizer(form.getFirst("insightId"));

		try {
			user = ResourceUtility.getUser(request);
			adminUtils = performAdminCheck(request, user);
		} catch (IllegalAccessException e) {
			classLogger.warn(
					"User is trying to remove user {} from having access to insight {} in project {} when not an admin",
					existingUserId, insightId, projectId);
			classLogger.error("Failed to remove insight user permission.", e);
			Map<String, String> errorMap = new HashMap<String, String>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 401);
		}

		try {
			adminUtils.removeInsightUser(existingUserId, existingUserType, projectId, insightId);
		} catch (Exception e) {
			classLogger.error("Failed to remove insight user permission.", e);
			Map<String, String> errorMap = new HashMap<String, String>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 400);
		}

		// log the operation
		classLogger.info("User has removed user {} from having access to insight {} in project {}", existingUserId,
				insightId, projectId);

		Map<String, Object> ret = new HashMap<String, Object>();
		ret.put("success", true);
		return WebUtility.getResponse(ret, 200);
	}

	/**
	 * Remove user permission for an insight
	 * 
	 * @param request
	 * @param form
	 * @return
	 */
	@POST
	@Produces("application/json")
	@Path("setInsightGlobal")
	public Response setInsightGlobal(@Context HttpServletRequest request, MultivaluedMap<String, String> form) {
		SecurityAdminUtils adminUtils = null;
		User user = null;

		String projectId = WebUtility.inputSQLSanitizer(form.getFirst("projectId"));
		String insightId = WebUtility.inputSQLSanitizer(form.getFirst("insightId"));
		boolean isGlobal = Boolean.parseBoolean(form.getFirst("isPublic"));
		String logPublic = isGlobal ? " public " : " private";

		try {
			user = ResourceUtility.getUser(request);
			adminUtils = performAdminCheck(request, user);
		} catch (IllegalAccessException e) {
			classLogger.warn("User is trying to set the insight {} in project {}{} when not an admin", insightId,
					projectId, logPublic);
			classLogger.error("Failed to update insight global.", e);
			Map<String, String> errorMap = new HashMap<String, String>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 401);
		}

		try {
			adminUtils.setInsightGlobalWithinProject(projectId, insightId, isGlobal);
			IProject project = Utility.getProject(projectId);
			InsightAdministrator admin = new InsightAdministrator(project.getInsightDatabase());
			admin.updateInsightGlobal(insightId, isGlobal);
		} catch (Exception e) {
			classLogger.error("Failed to update insight global.", e);
			Map<String, String> errorMap = new HashMap<String, String>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 400);
		}

		// log the operation
		classLogger.info("User has set the insight {} in project {} {}", insightId, projectId, logPublic.trim());

		Map<String, Object> ret = new HashMap<String, Object>();
		ret.put("success", true);
		return WebUtility.getResponse(ret, 200);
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
		projectId = WebUtility.inputSQLSanitizer(projectId);
		insightId = WebUtility.inputSQLSanitizer(insightId);
		searchTerm = WebUtility.inputSQLSanitizer(searchTerm);

		SecurityAdminUtils adminUtils = null;
		User user = null;
		try {
			user = ResourceUtility.getUser(request);
			adminUtils = performAdminCheck(request, user);
		} catch (IllegalAccessException e) {
			classLogger.warn(
					"User is trying to get all users who have access to insight {} in project {} when not an admin",
					insightId, projectId);
			classLogger.error("Failed to retrieve insight users no credentials.", e);
			Map<String, String> errorMap = new HashMap<String, String>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 401);
		}
		List<Map<String, Object>> ret = adminUtils.getInsightUsersNoCredentials(projectId, insightId, searchTerm, limit,
				offset);
		return WebUtility.getResponse(ret, 200);
	}

	/**
	 * Gives many people access to an insight, for an admin.
	 *
	 * @param request the request, whose session holds the admin
	 * @param form    {@code projectId}, {@code insightId}, {@code userpermissions},
	 *                a JSON list of rows with {@code userid}, {@code type} (the
	 *                person's login type) and {@code permission} (OWNER, EDIT or
	 *                READ_ONLY), and {@code endDate} (optional, for everyone in
	 *                {@code userpermissions}, an ISO date and time with a zone;
	 *                missing or blank, the access never ends)
	 * @return 200 when the access is given, 400 with the reason when it cannot be,
	 *         and 401 for a user who is not an admin
	 */
	@POST
	@Produces("application/json")
	@Path("addInsightUserPermissions")
	public Response addInsightUserPermissions(@Context HttpServletRequest request,
			MultivaluedMap<String, String> form) {
		SecurityAdminUtils adminUtils = null;
		User user = null;
		String projectId = WebUtility.inputSQLSanitizer(form.getFirst("projectId"));
		String insightId = WebUtility.inputSQLSanitizer(form.getFirst("insightId"));
		String endDate = ResourceUtility.readEndDate(form.getFirst("endDate"));
		try {
			user = ResourceUtility.getUser(request);
			adminUtils = performAdminCheck(request, user);
		} catch (IllegalAccessException e) {
			classLogger.warn("User is trying to add user permission to insight {} when not an admin", insightId);
			classLogger.error("Failed to add insight user permissions.", e);
			Map<String, String> errorMap = new HashMap<String, String>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 401);
		}
		// adding user permissions in bulk
		List<Map<String, String>> permission = new Gson().fromJson(form.getFirst("userpermissions"), List.class);
		try {
			AccessPermissionEnum.requireValidLevelNameOnEachRow(permission);
			adminUtils.addInsightUserPermissions(projectId, insightId, permission, user, endDate);
		} catch (Exception e) {
			classLogger.error("Failed to add insight user permissions.", e);
			Map<String, String> errorMap = new HashMap<String, String>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 400);
		}

		// log the operation
		classLogger.info("User has added user permissions to insight {}", insightId);

		Map<String, Object> ret = new HashMap<String, Object>();
		ret.put("success", true);
		return WebUtility.getResponse(ret, 200);
	}

	/**
	 * Remove user permissions for an insight, in bulk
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
		SecurityAdminUtils adminUtils = null;
		User user = null;
		String projectId = WebUtility.inputSQLSanitizer(form.getFirst("projectId"));
		String insightId = WebUtility.inputSQLSanitizer(form.getFirst("insightId"));
		try {
			user = ResourceUtility.getUser(request);
			adminUtils = performAdminCheck(request, user);
		} catch (IllegalAccessException e) {
			classLogger.warn("User is trying to remove usersfrom having access to insight {} when not an admin",
					insightId);
			classLogger.error("Failed to remove insight user permissions.", e);
			Map<String, String> errorMap = new HashMap<String, String>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 401);
		}
		try {
			List<Pair<String, String>> logins = ResourceUtility.readLogins(form.getFirst("ids"));
			adminUtils.removeInsightUsers(logins, projectId, insightId);
		} catch (Exception e) {
			classLogger.error("Failed to remove insight user permissions.", e);
			Map<String, String> errorMap = new HashMap<String, String>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 400);
		}

		// log the operation
		classLogger.info("User has removed users from having access to insight {}", insightId);

		Map<String, Object> ret = new HashMap<String, Object>();
		ret.put("success", true);
		return WebUtility.getResponse(ret, 200);
	}

	/**
	 * Approves requests for access to an insight, for an admin.
	 *
	 * @param request the request, whose session holds the admin
	 * @param form    {@code projectId}, {@code insightId}, {@code requests}, a JSON
	 *                list of rows with {@code requestid}, {@code userid},
	 *                {@code type} (the person's login type) and {@code permission}
	 *                (OWNER, EDIT or READ_ONLY), and {@code endDate} (optional, for
	 *                everyone in {@code requests}, an ISO date and time with a
	 *                zone; missing, the people with access keep the end date they
	 *                have and the others get access that never ends; blank gives
	 *                everyone access that never ends)
	 * @return 200 when the requests are approved, 400 with the reason when they
	 *         cannot be, and 401 for a user who is not an admin
	 */
	@POST
	@Produces("application/json")
	@Path("approveInsightUserAccessRequest")
	public Response approveInsightUserAccessRequest(@Context HttpServletRequest request,
			MultivaluedMap<String, String> form) {
		SecurityAdminUtils adminUtils = null;
		User user = null;
		String projectId = WebUtility.inputSQLSanitizer(form.getFirst("projectId"));
		String insightId = WebUtility.inputSQLSanitizer(form.getFirst("insightId"));
		String endDate = ResourceUtility.readEndDateOrRemoval(form.getFirst("endDate"));
		try {
			user = ResourceUtility.getUser(request);
			adminUtils = performAdminCheck(request, user);
		} catch (IllegalAccessException e) {
			classLogger.warn("User is trying to approve user request for permission to insight {} when not an admin",
					insightId);
			classLogger.error("Failed to approve insight user access request.", e);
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
			adminUtils.approveInsightUserAccessRequests(userId, userType, projectId, insightId, requests, endDate);
		} catch (Exception e) {
			classLogger.error("Failed to approve insight user access request.", e);
			Map<String, String> errorMap = new HashMap<String, String>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 400);
		}

		// log the operation
		classLogger.info("User has approved user access requests and added user permissions to project {} insigth {}",
				projectId, insightId);

		Map<String, Object> ret = new HashMap<String, Object>();
		ret.put("success", true);
		return WebUtility.getResponse(ret, 200);
	}

	/**
	 * Admin deny of user access requests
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
		SecurityAdminUtils adminUtils = null;

		User user = null;
		String projectId = WebUtility.inputSQLSanitizer(form.getFirst("projectId"));
		String insightId = WebUtility.inputSQLSanitizer(form.getFirst("insightId"));
		try {
			user = ResourceUtility.getUser(request);
			adminUtils = performAdminCheck(request, user);
		} catch (IllegalAccessException e) {
			classLogger.warn("User is trying to deny user request for permission to insight {} when not an admin",
					insightId);
			classLogger.error("Failed to deny insight user access request.", e);
			Map<String, String> errorMap = new HashMap<String, String>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 401);
		}

		// updating user access requests in bulk
		List<String> requestids = new Gson().fromJson(form.getFirst("requestids"), List.class);
		try {
			AccessToken token = user.getAccessToken(user.getPrimaryLogin());
			String userId = token.getId();
			String userType = token.getProvider().toString();
			adminUtils.denyInsightUserAccessRequests(userId, userType, projectId, insightId, requestids);
		} catch (Exception e) {
			classLogger.error("Failed to deny insight user access request.", e);
			Map<String, String> errorMap = new HashMap<String, String>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 400);
		}

		// log the operation
		classLogger.info("User has denied user access requests to insight {}", insightId);

		Map<String, Object> ret = new HashMap<String, Object>();
		ret.put("success", true);
		return WebUtility.getResponse(ret, 200);
	}

}
