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
package prerna.semoss.web.services.local;

import java.io.BufferedReader;
import java.io.IOException;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.javatuples.Pair;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.JsonSyntaxException;
import com.google.gson.ToNumberPolicy;
import com.google.gson.reflect.TypeToken;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.StreamingOutput;
import prerna.auth.AuthProvider;
import prerna.auth.User;
import prerna.auth.utils.SecurityAdminUtils;
import prerna.logging.SemossLogUtils;
import prerna.om.Insight;
import prerna.om.InsightStore;
import prerna.sablecc2.PixelRunner;
import prerna.sablecc2.PixelStreamUtility;
import prerna.sablecc2.comm.PixelJobManager;
import prerna.sablecc2.comm.PixelJobRunner;
import prerna.sablecc2.comm.PixelJobStatus;
import prerna.sablecc2.om.PixelOperationType;
import prerna.sablecc2.om.nounmeta.NounMetadata;
import prerna.util.Constants;
import prerna.util.ContentChangedException;
import prerna.util.Utility;
import prerna.util.ValueUtils;
import prerna.util.insight.InsightUtility;
import prerna.web.services.util.WebUtility;

public class ResourceUtility {

	private static final Logger classLogger = LogManager.getLogger(ResourceUtility.class);

	/** The key of the code that names what kind of refusal an error is */
	public static final String ERROR_CODE = "errorCode";

	private static final Set<String> allowAccessWithoutUsers = Set.of("config", "config/fetchCsrf");

	private static final Set<String> allowAccessWithoutLogin = new HashSet<>();
	static {
		// allow these for successful dropping of
		// sessions when browser is closed/refreshed
		// these do their own session checks
		allowAccessWithoutLogin.add("session/active");
		allowAccessWithoutLogin.add("session/cleanSession");
		allowAccessWithoutLogin.add("session/cancelCleanSession");
		allowAccessWithoutLogin.add("session/invalidateSession");

		allowAccessWithoutLogin.add("config");
		allowAccessWithoutLogin.add("config/fetchCsrf");
		allowAccessWithoutLogin.add("config/endpoints");
		allowAccessWithoutLogin.add("auth/logins");
		allowAccessWithoutLogin.add("auth/loginsAllowed");
		allowAccessWithoutLogin.add("auth/login");
		allowAccessWithoutLogin.add("auth/loginLDAP");
		allowAccessWithoutLogin.add("auth/changeADPassword");
		allowAccessWithoutLogin.add("auth/loginLinOTP");
		allowAccessWithoutLogin.add("auth/createUser");
		allowAccessWithoutLogin.add("auth/whoami");
		allowAccessWithoutLogin.add("auth/user/setupResetPassword");
		allowAccessWithoutLogin.add("auth/user/resetPassword");
		for (AuthProvider v : AuthProvider.values()) {
			allowAccessWithoutLogin.add("auth/userinfo/" + v.toString().toLowerCase());
			allowAccessWithoutLogin.add("auth/login/" + v.toString().toLowerCase());
			// each social.properties key routes too, such as ms for MICROSOFT
			for (String key : v.getSocialPrefixes()) {
				allowAccessWithoutLogin.add("auth/userinfo/" + key);
				allowAccessWithoutLogin.add("auth/login/" + key);
			}
		}
	}

	/**
	 * Get the user
	 * 
	 * @param request
	 * @return
	 * @throws IOException
	 */
	public static User getUser(@Context HttpServletRequest request) throws IllegalAccessException {
		HttpSession session = request.getSession(false);
		if (session == null) {
			throw new IllegalAccessException("User session is invalid");
		}

		User user = (User) session.getAttribute(Constants.SESSION_USER);
		if (user == null) {
			throw new IllegalAccessException("User session is invalid");
		}

		return user;
	}

	/**
	 * Returns the open insight with this id when it is the caller's: its own user
	 * is the same person as the caller ({@link Insight#belongsTo}). Knowing an
	 * insight's id is not enough, so a caller cannot run in, read or take over
	 * another person's insight by sending its id. Which session the request comes
	 * from does not matter: the same person reaches their insight from any session,
	 * as a client that sends no session cookie does on every call, and another
	 * person's insight stays closed even in the caller's own session. An endpoint
	 * answers another person's insight as one that is not open, so its answer does
	 * not tell whether the id exists.
	 *
	 * @param insightId the insight id the caller sent
	 * @param caller    the signed in user making the request, or null
	 * @return the insight, or null when it is not open or is not the caller's
	 */
	public static Insight getCallerInsight(String insightId, User caller) {
		if (insightId == null) {
			return null;
		}
		Insight insight = InsightStore.getInstance().get(insightId);
		return insight != null && insight.belongsTo(caller) ? insight : null;
	}

	/**
	 * A call an endpoint makes for the signed in user, for
	 * {@link ResourceUtility#respond} and {@link ResourceUtility#respondAsAdmin}.
	 */
	@FunctionalInterface
	public interface UserCall {

		/**
		 * @param user the signed in user
		 * @return the response body
		 * @throws IllegalAccessException   when the user may not do it, answered with
		 *                                  403
		 * @throws IllegalArgumentException for a bad request, answered with 400
		 * @throws Exception                for anything else, answered with 500
		 */
		Object call(User user) throws Exception;
	}

	/**
	 * Describes a call to {@link #respond} as a security-relevant event (a
	 * permission/role/group change), so it is also written to the security audit
	 * trail ({@link SemossLogUtils#logSecurityAuditEvent}), not just the ordinary
	 * application log. Every {@link #respondAsAdmin} call is audited automatically
	 * with {@code ADMIN_ACTION} - this is for the smaller set of permission
	 * changes a non-admin "owner" can make through plain {@link #respond} (e.g.
	 * granting another user access to a project or engine they own).
	 *
	 * @param eventType  a short, stable event name, e.g. "PERMISSION_GRANTED",
	 *                   "PERMISSION_REVOKED"
	 * @param targetType what kind of thing was acted on, e.g. "PROJECT",
	 *                   "ENGINE", "GROUP" (nullable)
	 * @param targetId   the id of the thing acted on (nullable)
	 */
	public record SecurityAuditEvent(String eventType, String targetType, String targetId) {
	}

	/**
	 * A call an endpoint makes for a signed in admin, for
	 * {@link ResourceUtility#respondAsAdmin(HttpServletRequest, String, Function, AdminCall)}.
	 *
	 * @param <T> the admin utilities the call uses
	 */
	@FunctionalInterface
	public interface AdminCall<T> {

		/**
		 * @param user       the signed in admin
		 * @param adminUtils the admin utilities, which prove the user is an admin
		 * @return the response body
		 * @throws Exception as for {@link UserCall#call(User)}
		 */
		Object call(User user, T adminUtils) throws Exception;
	}

	/**
	 * Runs a call for the signed in user and turns its outcome into the response:
	 * 200 with its result, 401 for a missing session, 403 for a user who may not do
	 * it, 400 for a bad request and 500 for anything else. Errors carry
	 * {@link Constants#ERROR_MESSAGE}, and unexpected ones
	 * {@link Constants#TECH_ERROR_MESSAGE} too. Every outcome is logged with the
	 * endpoint, such as {@code POST /Monolith/api/auth/group/addGroupMember}, the
	 * user and the action, a success included. The query string is left out of the
	 * logs.
	 *
	 * @param request the request, whose session holds the user
	 * @param action  what the call does, for the logs, such as
	 *                {@code "add user jdoe to group Sales"}
	 * @param call    the call
	 * @return the response
	 */
	public static Response respond(HttpServletRequest request, String action, UserCall call) {
		return respond(request, action, null, call);
	}

	/**
	 * {@link #respond} for a security-relevant call (a permission/role/group
	 * change) that is not behind {@link #respondAsAdmin} - see
	 * {@link SecurityAuditEvent}.
	 *
	 * @param request   the request, whose session holds the user
	 * @param action    what the call does, for the logs, such as
	 *                  {@code "add user jdoe to group Sales"}
	 * @param auditEvent the security audit classification for this call
	 * @param call      the call
	 * @return the response
	 */
	public static Response respond(HttpServletRequest request, String action, SecurityAuditEvent auditEvent,
			UserCall call) {
		String endpoint = request.getMethod() + " " + request.getRequestURI();
		String clientIp = WebUtility.getClientIp(request);
		User user;
		try {
			user = getUser(request);
		} catch (IllegalAccessException e) {
			classLogger.warn("[{}] A request without a signed in user tried to {}", endpoint, action);
			auditIfRelevant(auditEvent, null, null, clientIp, false, action);
			return errorResponse("User session is invalid", 401);
		}

		String userName = User.getSingleLogginName(user);
		try {
			Object result = call.call(user);
			classLogger.info("[{}] User {} was able to {}", endpoint, userName, action);
			auditIfRelevant(auditEvent, user.getPrimaryLoginToken() == null ? null : user.getPrimaryLoginToken().getId(),
					userName, clientIp, true, action);
			return WebUtility.getResponse(result, 200);
		} catch (IllegalAccessException e) {
			classLogger.warn("[{}] User {} is not allowed to {}: {}", endpoint, userName, action, e.getMessage());
			auditIfRelevant(auditEvent, user.getPrimaryLoginToken() == null ? null : user.getPrimaryLoginToken().getId(),
					userName, clientIp, false, action + ": " + e.getMessage());
			return errorResponse(e.getMessage(), 403);
		} catch (ContentChangedException e) {
			classLogger.warn("[{}] User {} could not {} from a copy that is no longer current: {}", endpoint, userName,
					action, e.getMessage());
			return changedResponse(e);
		} catch (IllegalArgumentException e) {
			classLogger.warn("[{}] User {} could not {}: {}", endpoint, userName, action, e.getMessage());
			auditIfRelevant(auditEvent, user.getPrimaryLoginToken() == null ? null : user.getPrimaryLoginToken().getId(),
					userName, clientIp, false, action + ": " + e.getMessage());
			return errorResponse(e.getMessage(), 400);
		} catch (Exception e) {
			classLogger.error("[{}] User {} failed to {}.", endpoint, userName, action, e);
			auditIfRelevant(auditEvent, user.getPrimaryLoginToken() == null ? null : user.getPrimaryLoginToken().getId(),
					userName, clientIp, false, action + ": " + e.getMessage());
			Map<String, String> errorMap = new HashMap<>();
			errorMap.put(Constants.ERROR_MESSAGE, "An unexpected error happened. Please reach out to an admin.");
			errorMap.put(Constants.TECH_ERROR_MESSAGE, e.getMessage());
			return WebUtility.getResponse(errorMap, 500);
		}
	}

	/**
	 * Writes {@code auditEvent} to the security audit trail if non-null. A null
	 * event (the common case - most {@link #respond} calls are routine reads or
	 * writes with no distinct security classification) is a no-op, so ordinary
	 * traffic never reaches {@code SECURITY_AUDIT_LOGS}.
	 */
	private static void auditIfRelevant(SecurityAuditEvent auditEvent, String actorUserId, String actorUserName,
			String actorIp, boolean success, String message) {
		if (auditEvent == null) {
			return;
		}
		SemossLogUtils.logSecurityAuditEvent(auditEvent.eventType(), actorUserId, actorUserName, actorIp,
				auditEvent.targetType(), auditEvent.targetId(), null, success, message, null);
	}

	/**
	 * {@link #respond} for admins only, for a call that needs admin utilities. The
	 * utilities' {@code getInstance}, such as
	 * {@code AdminSecurityGroupUtils::getInstance}, returns null for anyone who is
	 * not an admin, so it is the admin check: it runs once, anyone else is answered
	 * with 403, and the call gets the utilities, without the security database
	 * being asked again whether the user is an admin.
	 *
	 * @param <T>           the admin utilities
	 * @param request       the request, whose session holds the user
	 * @param action        what the call does, for the logs, such as "add a group"
	 * @param adminInstance returns the admin utilities, or null when the user is
	 *                      not an admin
	 * @param call          the call
	 * @return the response
	 */
	public static <T> Response respondAsAdmin(HttpServletRequest request, String action,
			Function<User, T> adminInstance, AdminCall<T> call) {
		return respond(request, action, new SecurityAuditEvent("ADMIN_ACTION", null, null), user -> {
			T adminUtils = adminInstance.apply(user);
			if (adminUtils == null) {
				throw new IllegalAccessException("This functionality is limited to only admins");
			}
			return call.call(user, adminUtils);
		});
	}

	/**
	 * {@link #respond} for admins only, for a call that needs no admin utilities:
	 * anyone else is answered with 403 before the call runs.
	 *
	 * @param request the request, whose session holds the user
	 * @param action  what the call does, for the logs, such as "add a group"
	 * @param call    the call
	 * @return the response
	 */
	public static Response respondAsAdmin(HttpServletRequest request, String action, UserCall call) {
		return respond(request, action, new SecurityAuditEvent("ADMIN_ACTION", null, null), user -> {
			if (!SecurityAdminUtils.userIsAdmin(user)) {
				throw new IllegalAccessException("This functionality is limited to only admins");
			}
			return call.call(user);
		});
	}

	/**
	 * @param message the error message
	 * @param status  the HTTP status
	 * @return a response carrying the message as {@link Constants#ERROR_MESSAGE}
	 */
	public static Response errorResponse(String message, int status) {
		Map<String, String> errorMap = new HashMap<>();
		errorMap.put(Constants.ERROR_MESSAGE, message);
		return WebUtility.getResponse(errorMap, status);
	}

	/**
	 * A 409 for a save made from a copy that is no longer current, such as an smss
	 * someone else saved after it was read. It carries the message and the
	 * {@link #ERROR_CODE} the caller recognizes the refusal by, so the page can
	 * offer to load the latest version.
	 *
	 * @param changed the refusal
	 * @return the response
	 */
	public static Response changedResponse(ContentChangedException changed) {
		Map<String, String> errorMap = new HashMap<>();
		errorMap.put(Constants.ERROR_MESSAGE, changed.getMessage());
		errorMap.put(ERROR_CODE, changed.getErrorCode());
		return WebUtility.getResponse(errorMap, 409);
	}

	/**
	 * Reads the login type a request gives for a person, such as {@code NATIVE}.
	 *
	 * @param value the request's value; a provider alias such as {@code ms} reads
	 *              as its provider
	 * @return the login type's stored label, or null when the request gives none
	 */
	public static String readLoginType(String value) {
		String type = ValueUtils.trimToNull(WebUtility.inputSQLSanitizer(value));
		return type == null ? null : AuthProvider.getProviderLabel(type);
	}

	/**
	 * Reads the people a request names in a JSON list. Each entry is a user id, or
	 * an object with an {@code id} and a {@code type}. A person given with no type
	 * takes the type of the id's sole login when the change is saved.
	 *
	 * @param json the JSON list
	 * @return each person's user id and login type, the type null when none is
	 *         given
	 * @throws IllegalArgumentException when the value is not a list of people
	 */
	public static List<Pair<String, String>> readLogins(String json) {
		List<Pair<String, String>> logins = new ArrayList<>();
		if (ValueUtils.isBlank(json)) {
			return logins;
		}
		JsonElement parsed;
		try {
			parsed = JsonParser.parseString(json);
		} catch (JsonParseException e) {
			throw new IllegalArgumentException("The people must be a list of user ids");
		}
		if (!parsed.isJsonArray()) {
			throw new IllegalArgumentException("The people must be a list of user ids");
		}
		for (JsonElement entry : parsed.getAsJsonArray()) {
			String id = null;
			String type = null;
			if (entry.isJsonObject()) {
				JsonObject person = entry.getAsJsonObject();
				id = jsonStringOrNull(person.get("id"));
				type = jsonStringOrNull(person.get("type"));
			} else if (entry.isJsonPrimitive()) {
				id = entry.getAsString();
			}
			if (ValueUtils.isBlank(id)) {
				throw new IllegalArgumentException("Each person must have a user id");
			}
			logins.add(Pair.with(WebUtility.inputSQLSanitizer(id.trim()), readLoginType(type)));
		}
		return logins;
	}

	/**
	 * Reads a JSON value as text.
	 *
	 * @return the text, or null for a missing value, a JSON null or an object
	 */
	private static String jsonStringOrNull(JsonElement value) {
		return value == null || !value.isJsonPrimitive() ? null : value.getAsString();
	}

	/**
	 * Parse the body of an incoming request that is either application/json or
	 * application/x-www-form-urlencoded into a single map of parameters.
	 *
	 * For JSON, nested types (objects, arrays, numbers, booleans) are preserved.
	 * For form-urlencoded, all values are returned as String (or List<String> if
	 * multiple values for the same key).
	 */
	public static Map<String, Object> parseRequestBody(HttpServletRequest request) throws IOException {
		Map<String, Object> params = new HashMap<>();
		String contentType = request.getContentType();
		if (contentType != null && contentType.toLowerCase().contains("application/json")) {
			StringBuilder jsonBuffer = new StringBuilder();
			try (BufferedReader reader = request.getReader()) {
				String line;
				while ((line = reader.readLine()) != null) {
					jsonBuffer.append(line);
				}
			}
			if (jsonBuffer.length() == 0) {
				return params;
			}
			Gson gson = new GsonBuilder().disableHtmlEscaping().setObjectToNumberStrategy(ToNumberPolicy.LONG_OR_DOUBLE)
					.create();
			Type mapType = new TypeToken<Map<String, Object>>() {
			}.getType();
			try {
				Map<String, Object> parsed = gson.fromJson(jsonBuffer.toString(), mapType);
				if (parsed != null) {
					params.putAll(parsed);
				}
			} catch (JsonSyntaxException e) {
				throw new IOException("Invalid JSON syntax in request body", e);
			}
		} else {
			Map<String, String[]> parameterMap = request.getParameterMap();
			for (Map.Entry<String, String[]> e : parameterMap.entrySet()) {
				String[] values = e.getValue();
				if (values == null || values.length == 0) {
					continue;
				}
				if (values.length == 1) {
					params.put(e.getKey(), values[0]);
				} else {
					params.put(e.getKey(), Arrays.asList(values));
				}
			}
		}
		return params;
	}

	/**
	 * Build a fresh insight, register it in the InsightStore, and execute the given
	 * pixel expression for the user attached to this request.
	 *
	 * Used by engine resource endpoints that wrap pixel reactor calls. Unlike
	 * {@link NameServer#runPixelJob}, this returns HTTP 400 when the resulting
	 * pixel run carries an {@link PixelOperationType#ERROR} or
	 * {@link PixelOperationType#INVALID_SYNTAX} op type, instead of the standard
	 * always-200 SEMOSS pixel response.
	 */
	public static Response runPixel(HttpServletRequest request, String expression) {
		User user;
		try {
			user = getUser(request);
		} catch (IllegalAccessException e) {
			Map<String, String> errorMap = new HashMap<>();
			errorMap.put(Constants.ERROR_MESSAGE, "User session is invalid");
			return WebUtility.getResponse(errorMap, 401);
		}
		HttpSession session = request.getSession(false);
		String sessionId = session != null ? session.getId() : null;

		Insight insight = new Insight();
		InsightStore.getInstance().put(insight);
		String insightId = insight.getInsightId();
		if (sessionId != null) {
			InsightStore.getInstance().addToSessionHash(sessionId, insightId);
		}
		insight.setUser(user);
		user.setZoneId(Utility.getApplicationZoneIdObj());

		if (!expression.endsWith(";")) {
			expression = expression + ";";
		}

		final PixelJobManager manager = PixelJobManager.getManager();
		final PixelJobRunner jobRunner = manager.makeJob(WebUtility.inputSanitizer(insightId), insight, sessionId,
				null);
		final String jobId = jobRunner.getJobId();
		jobRunner.addPixel(expression);
		jobRunner.run();
		PixelRunner pixelRunner = jobRunner.getRunner();

		int status = pixelRunHasError(pixelRunner) ? 400 : 200;

		// Cleanup runs as the afterWrite hook in PixelStreamUtility, so the job
		// and Insight stay alive until the response body has been fully written.
		final Insight finalInsight = insight;
		StreamingOutput stream = PixelStreamUtility.collectPixelData(pixelRunner, jobRunner,
				() -> cleanupAfterPixel(finalInsight, manager, jobId, jobRunner));

		if (stream == null) {
			classLogger.error("PixelStreamUtility returned a null streaming output for insight '{}' running '{}'",
					insightId, expression);
			cleanupAfterPixel(insight, manager, jobId, jobRunner);
			Map<String, Object> errorMap = new HashMap<>();
			errorMap.put("errorType", "unknown");
			errorMap.put(Constants.ERROR_MESSAGE, "Failed to build pixel response stream");
			return Response.status(500).entity(errorMap)
					.header("Cache-Control",
							"no-store, no-cache, must-revalidate, max-age=0, post-check=0, pre-check=0")
					.header("Pragma", "no-cache").build();
		}

		return Response.status(status).entity(stream)
				.header("Cache-Control", "no-store, no-cache, must-revalidate, max-age=0, post-check=0, pre-check=0")
				.header("Pragma", "no-cache").build();
	}

	/**
	 * Release per-request pixel resources: mark the job complete, remove it from
	 * the {@link PixelJobManager}, and drop the {@link Insight} (closes any
	 * Python/R environments and removes it from the {@link InsightStore}). Both
	 * cleanup branches are guarded so a failure in one does not skip the other.
	 * <p>
	 * Package-private so streaming endpoints in this package (e.g.
	 * {@link ModelEngineResource#llmStreaming}) can share the same post-stream
	 * cleanup contract.
	 */
	static void cleanupAfterPixel(Insight insight, PixelJobManager manager, String jobId, PixelJobRunner jobRunner) {
		try {
			if (jobRunner != null) {
				jobRunner.setStatus(PixelJobStatus.COMPLETE);
			}
			if (manager != null && jobId != null) {
				manager.clearJob(jobId);
				manager.removeJob(jobId);
			}
		} catch (Exception e) {
			classLogger.error("Failed to clear pixel job '{}' during post-stream cleanup", jobId, e);
		}
		try {
			if (insight != null) {
				InsightUtility.dropInsight(insight);
			}
		} catch (Exception e) {
			classLogger.error("Failed to drop insight '{}' during post-stream cleanup",
					insight == null ? null : insight.getInsightId(), e);
		}
	}

	/**
	 * Returns true if any of the runner's pixel results carry an op type that
	 * indicates the pixel itself failed (a reactor threw, or the expression was not
	 * parseable). Used to map a SEMOSS pixel error onto an HTTP 400.
	 */
	private static boolean pixelRunHasError(PixelRunner pixelRunner) {
		if (pixelRunner == null) {
			return false;
		}
		List<NounMetadata> results = pixelRunner.getResults();
		if (results == null || results.isEmpty()) {
			return false;
		}
		for (NounMetadata result : results) {
			if (result == null || result.getOpType() == null) {
				continue;
			}
			if (result.getOpType().contains(PixelOperationType.ERROR)
					|| result.getOpType().contains(PixelOperationType.INVALID_SYNTAX)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Returns the path of a request below its servlet, such as {@code auth/login}
	 * for {@code /Monolith/api/auth/login/}, without leading or trailing slashes.
	 * The container has already removed path parameters ({@code ;x=y}) and resolved
	 * {@code ..} segments, so this is the path the request is served by.
	 *
	 * @param request the incoming request
	 * @return the servlet-relative path, or an empty string for the servlet root
	 */
	public static String servletRelativePath(HttpServletRequest request) {
		String path = request.getPathInfo();
		if (path == null) {
			return "";
		}
		int start = path.startsWith("/") ? 1 : 0;
		int end = path.length() > start && path.endsWith("/") ? path.length() - 1 : path.length();
		return path.substring(start, end);
	}

	/**
	 * Checks whether a request may run before any user is registered.
	 *
	 * @param request the incoming request
	 * @return {@code true} when its servlet-relative path is one of the config
	 *         endpoints
	 */
	public static boolean canAccessWithoutUsers(HttpServletRequest request) {
		return allowAccessWithoutUsers.contains(servletRelativePath(request));
	}

	/**
	 * Checks whether a request may run without a signed-in user.
	 *
	 * @param request the incoming request
	 * @return {@code true} when its servlet-relative path is a login, session or
	 *         config endpoint
	 */
	public static boolean canAccessWithoutLogin(HttpServletRequest request) {
		return allowAccessWithoutLogin.contains(servletRelativePath(request));
	}
}
