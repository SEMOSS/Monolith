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

import jakarta.annotation.security.PermitAll;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.Response;
import prerna.auth.access.DelegatedPermissionQuery;
import prerna.auth.utils.EffectivePermissionUtils;
import prerna.auth.utils.SecurityAccessPermissionBatchUtils;
import prerna.auth.utils.SecurityAdminUtils;
import prerna.semoss.web.services.local.ResourceUtility;
import prerna.web.services.util.WebUtility;

/**
 * Bulk Access Management in admin mode: the same calls as
 * {@link PermissionBatchResource}, apart from reading the signed in person's
 * own usage limits, for admins only, where an admin can change and read any
 * project, engine, insight or custom group whatever their own access. The admin
 * check runs once, and the admin utilities it returns prove it to
 * {@link SecurityAccessPermissionBatchUtils}.
 */
@Path("/auth/admin/permissionBatch")
@PermitAll
public class AdminPermissionBatchResource {

	/**
	 * Validates batches without saving them.
	 *
	 * @param request the request, whose session holds the signed in admin; its form
	 *                field {@code batches} is the batches as JSON
	 * @return for each batch, its target and each change's index, whether it is
	 *         allowed, and why not when it is not
	 */
	@POST
	@Produces("application/json")
	@Path("/validatePermissionBatches")
	public Response validatePermissionBatches(@Context HttpServletRequest request) {
		String batches = request.getParameter("batches");
		return ResourceUtility.respondAsAdmin(request, "validate a permission batch as an admin",
				SecurityAdminUtils::getInstance, (user, adminUtils) -> SecurityAccessPermissionBatchUtils
						.validateBatches(adminUtils, user, SecurityAccessPermissionBatchUtils.readBatches(batches)));
	}

	/**
	 * Saves batches in one transaction, or none of them when any change cannot be
	 * made.
	 *
	 * @param request the request, whose session holds the signed in admin; its form
	 *                field {@code batches} is the batches as JSON
	 * @return how many targets and changes were saved, or the reasons nothing was
	 */
	@POST
	@Produces("application/json")
	@Path("/savePermissionBatches")
	public Response savePermissionBatches(@Context HttpServletRequest request) {
		String batches = request.getParameter("batches");
		return ResourceUtility.respondAsAdmin(request, "save a permission batch as an admin",
				SecurityAdminUtils::getInstance, (user, adminUtils) -> SecurityAccessPermissionBatchUtils
						.saveBatches(adminUtils, user, SecurityAccessPermissionBatchUtils.readBatches(batches)));
	}

	/**
	 * Every permission any engine or project gives an app, an agent or an engine,
	 * in admin mode, each one changeable.
	 *
	 * @param request     the request, whose session holds the signed in admin
	 * @param search      text the name or id of the target or grantee contains
	 * @param targetKind  PROJECT or ENGINE, what gives the permission, or none for
	 *                    either
	 * @param targetType  the target's type: a project's type, such as SKILL, or an
	 *                    engine's catalog type, such as MODEL
	 * @param granteeKind PROJECT or ENGINE, what is given the permission, or none
	 *                    for either
	 * @param granteeType the grantee's type in the same way, such as WORKSPACE
	 * @param limit       how many to return; none or 0 for all
	 * @param offset      how many to skip
	 * @return the page and how many match; 400 for a kind that is neither
	 */
	@GET
	@Produces("application/json")
	@Path("/getAllDelegatedPermissions")
	public Response getAllDelegatedPermissions(@Context HttpServletRequest request, @QueryParam("search") String search,
			@QueryParam("targetKind") String targetKind, @QueryParam("targetType") String targetType,
			@QueryParam("granteeKind") String granteeKind, @QueryParam("granteeType") String granteeType,
			@QueryParam("limit") int limit, @QueryParam("offset") int offset) {
		String searchTerm = WebUtility.inputSanitizer(search);
		String targetKindName = WebUtility.inputSanitizer(targetKind);
		String target = WebUtility.inputSanitizer(targetType);
		String granteeKindName = WebUtility.inputSanitizer(granteeKind);
		String grantee = WebUtility.inputSanitizer(granteeType);
		return ResourceUtility.respondAsAdmin(request, "list every permission engines and projects give as an admin",
				SecurityAdminUtils::getInstance,
				(user, adminUtils) -> SecurityAccessPermissionBatchUtils.getAllDelegatedPermissions(adminUtils, user,
						new DelegatedPermissionQuery(searchTerm, targetKindName, target, granteeKindName, grantee,
								limit, offset)));
	}

	/**
	 * Who can use a project or an engine now, or who is in or manages a custom
	 * group. Each member of a group is returned with the date their membership
	 * ends.
	 *
	 * @param request      the request, whose session holds the signed in admin
	 * @param resourceType PROJECT, ENGINE, TEAM or TEAM_MANAGERS
	 * @param id           the id of the project, engine or custom group
	 * @return the people, teams and grantees with their access, and what an admin
	 *         may change
	 */
	@GET
	@Produces("application/json")
	@Path("/getPermissions")
	public Response getPermissions(@Context HttpServletRequest request, @QueryParam("resourceType") String resourceType,
			@QueryParam("id") String id) {
		String resource = WebUtility.inputSQLSanitizer(id);
		return ResourceUtility.respondAsAdmin(request, "read the permissions on " + resource + " as an admin",
				SecurityAdminUtils::getInstance, (user, adminUtils) -> SecurityAccessPermissionBatchUtils
						.getPermissions(adminUtils, user, PermissionBatchResource.toTarget(resourceType, resource)));
	}

	/**
	 * The people to copy from a project, engine or custom group into another.
	 *
	 * @param request            the request, whose session holds the signed in
	 *                           admin
	 * @param sourceResourceType {@code PROJECT}, {@code ENGINE}, {@code TEAM} or
	 *                           {@code TEAM_MANAGERS}
	 * @param sourceId           the id of the project, engine or custom group to
	 *                           copy from
	 * @param targetResourceType {@code PROJECT}, {@code ENGINE}, {@code TEAM} or
	 *                           {@code TEAM_MANAGERS}
	 * @param targetId           the id of the project, engine or custom group to
	 *                           copy into
	 * @return one row for each person, with their access on the source and on the
	 *         target
	 */
	@GET
	@Produces("application/json")
	@Path("/getPermissionsToCopy")
	public Response getPermissionsToCopy(@Context HttpServletRequest request,
			@QueryParam("sourceResourceType") String sourceResourceType, @QueryParam("sourceId") String sourceId,
			@QueryParam("targetResourceType") String targetResourceType, @QueryParam("targetId") String targetId) {
		String source = WebUtility.inputSQLSanitizer(sourceId);
		String target = WebUtility.inputSQLSanitizer(targetId);
		return ResourceUtility.respondAsAdmin(request,
				"read the permissions to copy from " + source + " to " + target + " as an admin",
				SecurityAdminUtils::getInstance,
				(user, adminUtils) -> SecurityAccessPermissionBatchUtils.getPermissionsToCopy(adminUtils, user,
						PermissionBatchResource.toTarget(sourceResourceType, source),
						PermissionBatchResource.toTarget(targetResourceType, target)));
	}

	/**
	 * Everyone who can use a project or an engine in the end, one row per person.
	 *
	 * @param request      the request, whose session holds the signed in admin
	 * @param resourceType {@code PROJECT} or {@code ENGINE}
	 * @param id           the id of the project or engine
	 * @return one row for each person, with their access and where it comes from
	 */
	@GET
	@Produces("application/json")
	@Path("/getEffectivePermissions")
	public Response getEffectivePermissions(@Context HttpServletRequest request,
			@QueryParam("resourceType") String resourceType, @QueryParam("id") String id) {
		String resource = WebUtility.inputSQLSanitizer(id);
		return ResourceUtility.respondAsAdmin(request, "read the effective permissions on " + resource + " as an admin",
				SecurityAdminUtils::getInstance,
				(user, adminUtils) -> EffectivePermissionUtils.getEffectivePermissions(adminUtils, user,
						PermissionBatchResource.toTarget(resourceType, resource)));
	}

	/**
	 * How usage limits apply to one person on a model, with every step's rules and
	 * each team's total.
	 *
	 * @param request  the request, whose session holds the signed in admin
	 * @param engineId the model
	 * @param userId   the person
	 * @param userType the person's login type, required
	 * @return the path, with what each rule has used
	 */
	@GET
	@Produces("application/json")
	@Path("/getUsageLimitPath")
	public Response getUsageLimitPath(@Context HttpServletRequest request, @QueryParam("engineId") String engineId,
			@QueryParam("userId") String userId, @QueryParam("userType") String userType) {
		String engine = WebUtility.inputSQLSanitizer(engineId);
		String person = WebUtility.inputSQLSanitizer(userId);
		String type = WebUtility.inputSQLSanitizer(userType);
		return ResourceUtility.respondAsAdmin(request,
				"read how usage limits apply to " + person + " on model " + engine + " as an admin",
				SecurityAdminUtils::getInstance, (user, adminUtils) -> SecurityAccessPermissionBatchUtils
						.getUsageLimitPath(adminUtils, user, engine, person, type));
	}

}
