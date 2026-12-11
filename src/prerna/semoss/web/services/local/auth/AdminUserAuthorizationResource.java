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
import java.util.Locale;
import java.util.Map;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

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
import prerna.auth.AuthProvider;
import prerna.auth.User;
import prerna.auth.access.ModelUsageLimit;
import prerna.auth.utils.AbstractSecurityUtils;
import prerna.auth.utils.SecurityAdminUtils;
import prerna.auth.utils.SecurityModelUsageLimitUtils;
import prerna.auth.utils.SecurityUpdateUtils;
import prerna.semoss.web.services.local.ResourceUtility;
import prerna.util.Constants;
import prerna.util.ValueUtils;
import prerna.web.services.util.WebUtility;

@Path("/auth/admin/user")
@PermitAll
public class AdminUserAuthorizationResource extends AbstractAdminResource {

	private static final Logger classLogger = LogManager.getLogger(AdminUserAuthorizationResource.class);
	/**
	 * The registerUser form field for the person's all-models default, as JSON,
	 * empty for no limit defined
	 */
	private static final String MODEL_USAGE_LIMIT = "modelUsageLimit";
	private static final String USER_ID_REQUIRED = "The user id ('userId') cannot be null or empty";
	private static final String TYPE_REQUIRED = "The login type ('type') cannot be null or empty";

	@GET
	@Path("/isAdminUser")
	@Produces("application/json")
	public Response isAdminUser(@Context HttpServletRequest request) {
		User user = null;
		try {
			user = ResourceUtility.getUser(request);
		} catch (IllegalAccessException e) {
			Map<String, String> errorMap = new HashMap<>();
			errorMap.put(Constants.ERROR_MESSAGE, "User session is invalid");
			return WebUtility.getResponse(errorMap, 401);
		}

		boolean isAdmin = SecurityAdminUtils.userIsAdmin(user);
		return WebUtility.getResponse(isAdmin, 200);
	}

	/**
	 * Registers a person, with the signed in admin recorded as the account's
	 * creator. A native person needs an initial {@code password} that meets the
	 * password requirements. Their all-models default is sent as
	 * {@code modelUsageLimit} (JSON, empty or left out for no limit defined).
	 *
	 * @param request the request
	 * @param form    the form
	 * @return whether the person was registered
	 */
	@POST
	@Path("/registerUser")
	@Produces("application/json")
	public Response registerUser(@Context HttpServletRequest request, MultivaluedMap<String, String> form) {
		String newUserId = form.getFirst("userId");
		return ResourceUtility.respondAsAdmin(request, "register user " + newUserId, user -> {
			if (newUserId == null || newUserId.isEmpty()) {
				throw new IllegalArgumentException("The user id cannot be null or empty");
			}
			String type = requireLoginType(WebUtility.inputSanitizer(form.getFirst("type")));
			String name = WebUtility.inputSQLSanitizer(form.getFirst("name"));
			String email = WebUtility.inputSQLSanitizer(form.getFirst("email"));
			String phone = WebUtility.inputSanitizer(request.getParameter("phone"));
			String phoneExtension = WebUtility.inputSanitizer(request.getParameter("phoneextension"));
			String countryCode = WebUtility.inputSanitizer(request.getParameter("countrycode"));
			Boolean newUserAdmin = Boolean.parseBoolean(form.getFirst("admin"));
			Boolean publisher = Boolean.parseBoolean(form.getFirst("publisher"));
			Boolean exporter = Boolean.parseBoolean(form.getFirst("exporter"));
			String password = WebUtility.inputSQLSanitizer(form.getFirst("password"));
			ModelUsageLimit modelUsageLimit = SecurityModelUsageLimitUtils.readJson(form.getFirst(MODEL_USAGE_LIMIT));

			// each check throws an IllegalArgumentException, answered with 400
			if (email != null && !email.isEmpty()) {
				AbstractSecurityUtils.validEmail(email, true);
			}
			if (phone != null && !phone.isEmpty()) {
				phone = AbstractSecurityUtils.formatPhone(phone);
			}
			// A native user signs in with the initial password set here, so it is
			// required; other login types sign in with their provider and keep no password
			if (AuthProvider.NATIVE.getLabel().equals(type)) {
				AbstractSecurityUtils.validPassword(newUserId, AuthProvider.NATIVE, password);
			}

			return SecurityUpdateUtils.registerUser(user, newUserId, name, email, password, type, phone, phoneExtension,
					countryCode, newUserAdmin, publisher, exporter, modelUsageLimit);
		});
	}

	/**
	 * Set user as publisher
	 * 
	 * @param request
	 * @param form
	 * @return
	 */
	@POST
	@Path("/setUserPublisher")
	@Produces("application/json")
	public Response setUserPublisher(@Context HttpServletRequest request, MultivaluedMap<String, String> form) {
		SecurityAdminUtils adminUtils = null;
		User user = null;
		try {
			user = ResourceUtility.getUser(request);
			adminUtils = performAdminCheck(request, user);
		} catch (IllegalAccessException e) {
			classLogger.error("Failed to update user publisher.", e);
			Map<String, String> errorMap = new HashMap<String, String>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 401);
		}

		String userId = WebUtility.inputSQLSanitizer(form.getFirst("userId"));
		String type = AuthProvider.getProviderLabel(WebUtility.inputSQLSanitizer(form.getFirst("type")));
		boolean isPublisher = Boolean.parseBoolean(form.getFirst("isPublisher"));

		try {
			adminUtils.setUserPublisher(ValueUtils.requireNonBlank(userId, USER_ID_REQUIRED),
					ValueUtils.requireNonBlank(type, TYPE_REQUIRED), isPublisher);
		} catch (Exception e) {
			classLogger.error("Failed to update user publisher.", e);
			Map<String, String> errorMap = new HashMap<String, String>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 400);
		}

		Map<String, Object> ret = new HashMap<String, Object>();
		ret.put("success", true);
		return WebUtility.getResponse(ret, 200);
	}

	/**
	 * Set user as locked/unlocked
	 * 
	 * @param request
	 * @param form
	 * @return
	 */
	@POST
	@Path("/setUserLocked")
	@Produces("application/json")
	public Response setUserLocked(@Context HttpServletRequest request, MultivaluedMap<String, String> form) {
		SecurityAdminUtils adminUtils = null;
		User user = null;
		try {
			user = ResourceUtility.getUser(request);
			adminUtils = performAdminCheck(request, user);
		} catch (IllegalAccessException e) {
			classLogger.error("Failed to update user locked.", e);
			Map<String, String> errorMap = new HashMap<String, String>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 401);
		}

		String userId = WebUtility.inputSQLSanitizer(form.getFirst("userId"));
		String type = AuthProvider.getProviderLabel(WebUtility.inputSQLSanitizer(form.getFirst("type")));
		boolean isLocked = Boolean.parseBoolean(form.getFirst("isLocked"));

		try {
			adminUtils.setUserLock(ValueUtils.requireNonBlank(userId, USER_ID_REQUIRED),
					ValueUtils.requireNonBlank(type, TYPE_REQUIRED), isLocked);
		} catch (Exception e) {
			classLogger.error("Failed to update user locked.", e);
			Map<String, String> errorMap = new HashMap<String, String>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 400);
		}

		Map<String, Object> ret = new HashMap<String, Object>();
		ret.put("success", true);
		return WebUtility.getResponse(ret, 200);
	}

	/**
	 * Edit user properties. The user JSON can carry the person's all-models default
	 * as {@code model_usage_limit}, null for no limit defined; without the key, the
	 * default is kept as it is.
	 *
	 * @param request
	 * @param form
	 * @return true if the edition was performed
	 */
	@POST
	@Path("/editUser")
	@Produces("application/json")
	public Response editUser(@Context HttpServletRequest request, MultivaluedMap<String, String> form) {
		SecurityAdminUtils adminUtils = null;
		User user = null;
		try {
			user = ResourceUtility.getUser(request);
			adminUtils = performAdminCheck(request, user);
		} catch (IllegalAccessException e) {
			classLogger.error("Failed to update user.", e);
			Map<String, String> errorMap = new HashMap<String, String>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 401);
		}

		Gson gson = new Gson();
		Map<String, Object> userInfo = gson.fromJson(form.getFirst("user"), Map.class);

		Boolean adminChange = null;
		if (userInfo.containsKey("admin")) {
			if (userInfo.get("admin") instanceof Number) {
				adminChange = ((Number) userInfo.get("admin")).intValue() == 1;
				classLogger.info("User has edited user {} to admin level {}", userInfo.get("id"),
						userInfo.get("admin"));
			} else {
				adminChange = Boolean.parseBoolean(userInfo.get("admin") + "");
				classLogger.info("User has edited user {} to admin level {}", userInfo.get("id"),
						userInfo.get("admin"));
			}
		}

		if (adminChange != null && !adminChange) {
			// if you are making this user not an admin
			// need to make sure they are not the last admin for the instance
			synchronized (AdminUserAuthorizationResource.class) {
				int numAdmins = adminUtils.getNumAdmins();
				if (numAdmins == 1) {
					Object[] adminUser = adminUtils.getAdminUserIdAndType();
					String thisUserId = userInfo.get("id") + "";
					String thisUserType = userInfo.get("type") + "";
					if (thisUserId.equals(adminUser[0]) && thisUserType.equals(adminUser[1])) {
						Map<String, String> errorMap = new HashMap<String, String>();
						errorMap.put(Constants.ERROR_MESSAGE,
								"You cannot remove the last admin from having admin level permissions. Please assign a new admin before removing admin access.");
						return WebUtility.getResponse(errorMap, 400);
					}
				}
			}
		}

		boolean ret = false;
		try {
			ret = adminUtils.editUser(userInfo);
		} catch (IllegalArgumentException e) {
			Map<String, String> retMap = new HashMap<>();
			retMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(retMap, 400);
		}
		if (!ret) {
			Map<String, String> retMap = new HashMap<>();
			retMap.put(Constants.ERROR_MESSAGE, "Unknown error occurred with updating user. Please try again.");
			return WebUtility.getResponse(retMap, 400);
		}
		return WebUtility.getResponse(ret, 200);
	}

	@POST
	@Path("/deleteUser")
	@Produces("application/json")
	public Response deleteUser(@Context HttpServletRequest request, MultivaluedMap<String, String> form) {
		SecurityAdminUtils adminUtils = null;
		User user = null;
		try {
			user = ResourceUtility.getUser(request);
			adminUtils = performAdminCheck(request, user);
		} catch (IllegalAccessException e) {
			classLogger.error("Failed to delete user.", e);
			Map<String, String> errorMap = new HashMap<String, String>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 401);
		}

		String userIdToDelete = WebUtility.inputSQLSanitizer(form.getFirst("userId"));
		String userTypeToDelete = AuthProvider.getProviderLabel(WebUtility.inputSQLSanitizer(form.getFirst("type")));
		if (userIdToDelete == null || userIdToDelete.isBlank() || userTypeToDelete == null
				|| userTypeToDelete.isBlank()) {
			// a user is an id and a login type; without the type, the last-admin check
			// below would look for a user that does not exist
			return ResourceUtility.errorResponse("The user id ('userId') and login type ('type') are required", 400);
		}

		boolean isDeletedUserAdmin = adminUtils.userIsAdmin(userIdToDelete, userTypeToDelete);
		if (isDeletedUserAdmin) {
			// need to make sure there are other admins and we are not deleting the last
			// admin
			if (!adminUtils.otherAdminsExist(userIdToDelete, userTypeToDelete)) {
				Map<String, String> errorMap = new HashMap<String, String>();
				errorMap.put(Constants.ERROR_MESSAGE,
						"You cannot delete this user as it is the last admin. Please assign a new admin before deleting this user.");
				return WebUtility.getResponse(errorMap, 400);
			}
		}

		// log the operation
		classLogger.info("User has deleted user {} with provider {}", userIdToDelete, userTypeToDelete);

		boolean success = adminUtils.deleteUser(userIdToDelete, userTypeToDelete);
		return WebUtility.getResponse(success, 200);
	}

	/**
	 * Returns the label of a login type a request sends, such as NATIVE for
	 * "native" or MICROSOFT for "ms". Any provider SEMOSS has is accepted, whether
	 * or not its login is turned on here.
	 *
	 * @param type the login type the request sends
	 * @return the provider's label
	 * @throws IllegalArgumentException when the type is missing or names no
	 *                                  provider
	 */
	private static String requireLoginType(String type) {
		String sent = ValueUtils.requireNonBlank(type, TYPE_REQUIRED);
		AuthProvider provider = AuthProvider.getSocialPropKeysToEnum().get(sent.trim().toLowerCase(Locale.ROOT));
		if (provider == null) {
			throw new IllegalArgumentException(
					"The login type ('type') is not a known login type. Received value = " + sent);
		}
		return provider.getLabel();
	}

	@GET
	@Path("/getAllUsers")
	@Produces("application/json")
	public Response getAllUsers(@Context HttpServletRequest request, @QueryParam("filterWord") String searchTerm,
			@QueryParam("limit") long limit, @QueryParam("offset") long offset) {
		searchTerm = WebUtility.inputSQLSanitizer(searchTerm);
		SecurityAdminUtils adminUtils = null;
		User user = null;
		try {
			user = ResourceUtility.getUser(request);
			adminUtils = performAdminCheck(request, user);
		} catch (IllegalAccessException e) {
			classLogger.error("Failed to search term.", e);
			Map<String, String> errorMap = new HashMap<String, String>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 401);
		}

		List<Map<String, Object>> ret = adminUtils.getAllUsers(searchTerm, limit, offset);
		return WebUtility.getResponse(ret, 200);
	}

	@GET
	@Path("/getNumUsers")
	@Produces("application/json")
	public Response getNumUsers(@Context HttpServletRequest request, @QueryParam("filterWord") String searchTerm) {
		SecurityAdminUtils adminUtils = null;
		User user = null;
		try {
			user = ResourceUtility.getUser(request);
			adminUtils = performAdminCheck(request, user);
		} catch (IllegalAccessException e) {
			classLogger.error("Failed to retrieve num users.", e);
			Map<String, String> errorMap = new HashMap<String, String>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 401);
		}

		Long ret = adminUtils.getNumUsers(searchTerm);
		return WebUtility.getResponse(ret, 200);
	}

	@GET
	@Path("/getAllAPIUsers")
	@Produces("application/json")
	public Response getAllAPIUsers(@Context HttpServletRequest request, @QueryParam("filterWord") String searchTerm,
			@QueryParam("limit") long limit, @QueryParam("offset") long offset) {
		searchTerm = WebUtility.inputSQLSanitizer(searchTerm);
		SecurityAdminUtils adminUtils = null;
		User user = null;
		try {
			user = ResourceUtility.getUser(request);
			adminUtils = performAdminCheck(request, user);
		} catch (IllegalAccessException e) {
			classLogger.error("Failed to search term.", e);
			Map<String, String> errorMap = new HashMap<String, String>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 401);
		}

		List<Map<String, Object>> ret = adminUtils.getAllAPIUsers(searchTerm, limit, offset);
		return WebUtility.getResponse(ret, 200);
	}

	@GET
	@Path("/getNumAPIUsers")
	@Produces("application/json")
	public Response getNumAPIUsers(@Context HttpServletRequest request, @QueryParam("filterWord") String searchTerm) {
		SecurityAdminUtils adminUtils = null;
		User user = null;
		try {
			user = ResourceUtility.getUser(request);
			adminUtils = performAdminCheck(request, user);
		} catch (IllegalAccessException e) {
			classLogger.error("Failed to retrieve num users.", e);
			Map<String, String> errorMap = new HashMap<String, String>();
			errorMap.put(Constants.ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 401);
		}

		Long ret = adminUtils.getNumAPIUsers(searchTerm);
		return WebUtility.getResponse(ret, 200);
	}

	/**
	 * What a person can use now, and how they get through each dependency link, as
	 * {@link SecurityAdminUtils#getUserCatalogAccess} reads it: every engine and
	 * project they can use, with their level on each and where it comes from (their
	 * own grant, a custom team's grant, or the item being public), and every link
	 * their calls reach from those, with whether they can use its dependency
	 * themselves, reach it through delegated permissions on every path, or reach it
	 * on a path that nothing covers. Grants and team memberships that have ended do
	 * not count.
	 *
	 * @param request  the request, whose session holds the admin
	 * @param userId   the person's login id
	 * @param userType the login's type, such as {@code NATIVE}; without it the id
	 *                 alone is matched
	 * @return {@code userId}, {@code userType}, {@code access}, a row for each
	 *         engine and then each project, {@code links}, a row for each link
	 *         reached, and {@code reachedIds}, the engines and projects reached
	 *         only through delegated permissions; 400 without a user id, and 403
	 *         for a user who is not an admin
	 */
	@GET
	@Path("/getUserCatalogAccess")
	@Produces("application/json")
	public Response getUserCatalogAccess(@Context HttpServletRequest request, @QueryParam("userId") String userId,
			@QueryParam("userType") String userType) {
		String sentUserId = WebUtility.inputSQLSanitizer(userId);
		String sentUserType = ValueUtils.trimToNull(WebUtility.inputSanitizer(userType));
		return ResourceUtility.respondAsAdmin(request, "read the catalog access of user " + sentUserId, user -> {
			String id = ValueUtils.requireNonBlank(sentUserId, USER_ID_REQUIRED);
			Map<String, Object> ret = new HashMap<>();
			ret.put("userId", id);
			ret.put("userType", sentUserType);
			// The person's access, the links their calls reach and how they get through
			// each, and what they reach only through delegated permissions
			ret.putAll(SecurityAdminUtils.getUserCatalogAccess(id, sentUserType));
			return ret;
		});
	}

}
