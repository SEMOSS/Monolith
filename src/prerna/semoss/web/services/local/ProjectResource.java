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

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileFilter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.UUID;
import java.util.Vector;
import java.util.concurrent.locks.ReentrantLock;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.commons.io.FileUtils;
import org.apache.commons.io.FilenameUtils;
import org.apache.commons.io.filefilter.WildcardFileFilter;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.json.JSONException;
import org.json.JSONObject;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import jakarta.annotation.security.PermitAll;
import jakarta.servlet.ServletContext;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.container.ResourceContext;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.EntityTag;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Request;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.Response.ResponseBuilder;
import jakarta.ws.rs.core.StreamingOutput;
import prerna.auth.User;
import prerna.auth.utils.AbstractSecurityUtils;
import prerna.auth.utils.SecurityAdminUtils;
import prerna.auth.utils.SecurityInsightUtils;
import prerna.auth.utils.SecurityProjectUtils;
import prerna.cluster.util.ClusterUtil;
import prerna.engine.api.IEngine;
import prerna.engine.impl.CaseInsensitiveProperties;
import prerna.engine.impl.SmssEditCopy;
import prerna.engine.impl.SmssFile;
import prerna.engine.impl.SmssFileSettingsGuard;
import prerna.engine.impl.SmssUtilities;
import prerna.io.connector.couch.CouchException;
import prerna.io.connector.couch.CouchUtil;
import prerna.notifications.NotificationDbUtils;
import prerna.om.Insight;
import prerna.om.ThreadStore;
import prerna.project.api.IProject;
import prerna.project.impl.ProjectExternalAgent;
import prerna.project.impl.ProjectRemoteMCP;
import prerna.reactor.IReactor;
import prerna.sablecc2.PixelRunner;
import prerna.sablecc2.PixelStreamUtility;
import prerna.sablecc2.PixelUtility;
import prerna.sablecc2.om.NounStore;
import prerna.sablecc2.om.nounmeta.NounMetadata;
import prerna.upload.CatalogImageUploader;
import prerna.util.AssetUtility;
import prerna.util.Constants;
import prerna.util.ContentChangedException;
import prerna.util.DefaultImageGeneratorUtil;
import prerna.util.EmailUtility;
import prerna.util.EngineUtility;
import prerna.util.NotificationConstants;
import prerna.util.ProjectSyncUtility;
import prerna.util.Utility;
import prerna.util.ValueUtils;
import prerna.web.requests.OverrideParametersServletRequest;
import prerna.web.services.util.CatalogImageResponse;
import prerna.web.services.util.WebUtility;

/**
 * Endpoints of one project, whose id is part of the path: its smss, its custom
 * reactors, its landing page and assets, the images of the project and its
 * insights, and the jdbc endpoints that run SQL on an insight. The save of a
 * project's smss is shared with the admin endpoint.
 */
@Path("/project-{projectId}")
@PermitAll
public class ProjectResource {

	private static final Logger classLogger = LogManager.getLogger(ProjectResource.class);

	private static final String DIR_SEPARATOR = java.nio.file.FileSystems.getDefault().getSeparator();
	// the table after a FROM, which the jdbc endpoints
	// match against the insight's frame names
	private static final Pattern FROM_TABLE = Pattern.compile("\\bFROM\\s+([\\w\\.]+)", Pattern.CASE_INSENSITIVE);
	private static String defaultEmbedLogo = null;
	private static boolean noLogo = false;

	/**
	 * Checks that the user can view the project.
	 *
	 * @param user      the calling user
	 * @param projectId the project
	 * @return true when the user can view it
	 * @throws IllegalAccessException when the project does not exist or the user
	 *                                cannot view it
	 */
	private boolean canAccessProject(User user, String projectId) throws IllegalAccessException {
		if (!SecurityProjectUtils.userCanViewProject(user, projectId)) {
			throw new IllegalAccessException("Project " + projectId + " does not exist or user does not have access");
		}

		return true;
	}

	/**
	 * Checks that the user can view the project or that the project is
	 * discoverable.
	 *
	 * @param user      the calling user
	 * @param projectId the project
	 * @return true when one of the two holds
	 * @throws IllegalAccessException when the project does not exist, or is not
	 *                                discoverable and the user cannot view it
	 */
	private boolean canAccessOrDiscoverableProject(User user, String projectId) throws IllegalAccessException {
		if (!SecurityProjectUtils.userCanViewProject(user, projectId)
				&& !SecurityProjectUtils.projectIsDiscoverable(projectId)) {
			throw new IllegalAccessException("Project " + projectId + " does not exist or user does not have access");
		}

		return true;
	}

	/**
	 * Checks that the user can view the insight.
	 *
	 * @param user      the calling user
	 * @param projectId the project of the insight
	 * @param insightId the id the insight is saved with
	 * @return true when the user can view it
	 * @throws IllegalAccessException when the insight does not exist or the user
	 *                                cannot view it
	 */
	private boolean canAccessInsight(User user, String projectId, String insightId) throws IllegalAccessException {
		if (!SecurityInsightUtils.userCanViewInsight(user, projectId, insightId)) {
			throw new IllegalAccessException("Insight does not exist or user does not have access to view");
		}

		return true;
	}

	/**
	 * Answers a call for a project that Utility.getProject could not open.
	 *
	 * @param projectId the project
	 * @return a 400 that names the project
	 */
	private static Response couldNotOpenProject(String projectId) {
		return ResourceUtility.errorResponse("Project " + projectId + " could not be opened", 400);
	}

	/**
	 * Saves new smss content for this project, sent in the {@code smss} form
	 * parameter, and opens the project again with it, as {@link #saveSmssFile}
	 * does. Only the project owner may call this; an admin who does not own the
	 * project saves through the admin endpoint.
	 *
	 * @param request   the incoming HTTP request, with the user session and the
	 *                  {@code smss} and {@code smssHash} parameters
	 * @param projectId the project to update
	 * @return 200 with {@code {"success": true}} and the new {@code smssHash}; 400
	 *         with the reason when the content cannot be saved; 401 if the user is
	 *         not the project owner; 403 when the content changes external MCP
	 *         settings the user cannot change; 409 with {@code errorCode}
	 *         {@code SMSS_CHANGED} when the smss changed since the {@code smssHash}
	 *         was read
	 */
	@POST
	@Path("/updateSmssFile")
	@Produces("application/json;charset=utf-8")
	public Response updateSmssFile(@Context HttpServletRequest request, @PathParam("projectId") String projectId) {
		// userIsOwner below also looks the id up in the PROJECT table, so only the id
		// of a known project reaches the smss file path
		projectId = WebUtility.safePathSegment(WebUtility.inputSanitizer(projectId));
		if (!WebUtility.isSafePathSegment(projectId)) {
			Map<String, String> errorMap = new HashMap<>();
			errorMap.put(Constants.ERROR_MESSAGE, "Invalid project id");
			return WebUtility.getResponse(errorMap, 400);
		}
		User user = null;
		try {
			user = ResourceUtility.getUser(request);
		} catch (IllegalAccessException e) {
			Map<String, String> errorMap = new HashMap<>();
			errorMap.put("error", "User session is invalid");
			return WebUtility.getResponse(errorMap, 401);
		}
		// Only an owner saves here, admins included; an admin who does not own the
		// project saves through /auth/admin/project/updateSmssFile
		if (!SecurityProjectUtils.userIsOwner(user, projectId)) {
			Map<String, String> errorMap = new HashMap<>();
			errorMap.put("error",
					"Project " + projectId
							+ " does not exist or user does not have permissions to update the smss of the project. "
							+ "User must be the owner to perform this function.");
			return WebUtility.getResponse(errorMap, 401);
		}

		try {
			return WebUtility.getResponse(saveSmssFile(user, null, projectId, request.getParameter("smss"),
					request.getParameter(SmssEditCopy.SMSS_HASH)), 200);
		} catch (ContentChangedException e) {
			return ResourceUtility.changedResponse(e);
		} catch (IllegalAccessException e) {
			return ResourceUtility.errorResponse(e.getMessage(), 403);
		} catch (IllegalArgumentException e) {
			return ResourceUtility.errorResponse(e.getMessage(), 400);
		}
	}

	/**
	 * Saves new smss content for a project and opens the project again with it. The
	 * save is made from the copy of the smss the user read: it goes through only
	 * while the smss is still as that copy was ({@link SmssEditCopy}), and holds
	 * the project's lock so no other save comes between the check and the write.
	 * The hidden values the new content left untouched are kept, and the smss file
	 * is put back as it was when the project does not open with the new content.
	 * Once the save goes through, a changed {@code PROJECT_DISPLAY_NAME} is also
	 * saved to the security database, which catalog listings, page headers and
	 * search read the name from. The caller has checked that the user may update
	 * the project: its owner, or an admin through the admin endpoint. When only
	 * admins can point a project at an external MCP server, an owner who is not an
	 * admin cannot change the external MCP endpoint a project has, or add external
	 * MCP keys to a project that has none
	 * ({@link ProjectRemoteMCP#requireUserCanSaveSmss}). Nobody changes an external
	 * agent's address or sign in here
	 * ({@link ProjectExternalAgent#requireSmssKeepsConnection}).
	 *
	 * @param user           the user saving the smss, for the notification
	 * @param adminUtils     the admin utilities when an admin saves through the
	 *                       admin endpoint, which saves a changed display name in
	 *                       admin mode; null when the project's owner saves
	 * @param projectId      the project
	 * @param newSmssContent the new content of the smss file
	 * @param smssHash       the hash that came with the copy the user edited
	 * @return the response body, which says the save went through and carries the
	 *         new {@code smssHash}
	 * @throws ContentChangedException  when the smss changed since that copy was
	 *                                  read
	 * @throws IllegalAccessException   when the content changes the external MCP
	 *                                  endpoint or adds external MCP keys, and the
	 *                                  user cannot, or when it changes an external
	 *                                  agent's connection
	 * @throws IllegalArgumentException when the content cannot be saved or no hash
	 *                                  is given, with the reason
	 */
	public static Map<String, Object> saveSmssFile(User user, SecurityAdminUtils adminUtils, String projectId,
			String newSmssContent, String smssHash) throws IllegalAccessException {
		ReentrantLock lock = ProjectSyncUtility.getProjectLock(projectId);
		lock.lock();
		try {
			return saveSmssFileWhileLocked(user, adminUtils, projectId, newSmssContent, smssHash);
		} finally {
			lock.unlock();
		}
	}

	/**
	 * Saves the new settings of a project and opens the project with them. The
	 * caller of this method holds the lock of the project. When the project cannot
	 * be opened with the new file, the old one is put back.
	 *
	 * @param user           the user who saves. Only an admin can have the project
	 *                       open another file outside its folder
	 * @param adminUtils     the admin access of the user, or null for a call that
	 *                       is not one of an admin
	 * @param projectId      the project
	 * @param newSmssContent the new settings, where a secret that was not changed
	 *                       is still hidden
	 * @param smssHash       the hash of the settings the user edited, to notice a
	 *                       save by someone else
	 * @return the result, with the hash for the next save
	 * @throws IllegalAccessException   when the settings change external MCP
	 *                                  settings the user cannot change
	 * @throws IllegalArgumentException when no settings are sent, they are not
	 *                                  allowed, or the project cannot be opened
	 */
	private static Map<String, Object> saveSmssFileWhileLocked(User user, SecurityAdminUtils adminUtils,
			String projectId, String newSmssContent, String smssHash) throws IllegalAccessException {
		if (newSmssContent == null) {
			throw new IllegalArgumentException("Send the new content of the smss file as smss");
		}
		IProject project = Utility.getProject(projectId);
		if (project == null) {
			throw new IllegalArgumentException("Project " + projectId + " could not be opened to save its smss");
		}
		String currentSmssFileLocation = project.getSmssFilePath();
		File currentSmssFile = new File(currentSmssFileLocation);
		if (!currentSmssFile.exists() || !currentSmssFile.isFile()) {
			throw new IllegalArgumentException("Could not find current project smss file");
		}
		SmssEditCopy.requireCurrent(project, smssHash);

		// using the current smss properties
		// and the new file contents
		// unconceal any hidden values that have not been altered
		Properties currentSmssProperties = project.getSmssProp();
		String unconcealedNewSmssContent = SmssUtilities.unconcealSmssSensitiveInfo(newSmssContent,
				currentSmssProperties);
		String oldDisplayName = currentSmssProperties.getProperty(Constants.PROJECT_DISPLAY_NAME);
		String newDisplayName;

		// validate the new SMSS
		// that the user is not doing something they cannot do
		// like update the project id / alias
		{
			Properties newProp = new CaseInsensitiveProperties(Utility.loadPropertiesString(newSmssContent));
			if (!Objects.equals(newProp.get(Constants.PROJECT), currentSmssProperties.get(Constants.PROJECT))
					|| !Objects.equals(newProp.get(Constants.PROJECT_ALIAS),
							currentSmssProperties.get(Constants.PROJECT_ALIAS))
					|| !Objects.equals(newProp.get(Constants.PROJECT_TYPE),
							currentSmssProperties.get(Constants.PROJECT_TYPE))) {
				throw new IllegalArgumentException("The project id, project name, and project type cannot be changed");
			}
			newDisplayName = newProp.getProperty(Constants.PROJECT_DISPLAY_NAME);
			// the external MCP keys as the project reads them once the content is saved
			ProjectRemoteMCP.requireUserCanSaveSmss(user, project,
					Utility.loadPropertiesString(unconcealedNewSmssContent));
			ProjectExternalAgent.requireSmssKeepsConnection(project,
					Utility.loadPropertiesString(unconcealedNewSmssContent));
			SmssFileSettingsGuard.requireUserCanSave(user, project,
					Utility.loadPropertiesString(unconcealedNewSmssContent));
		}

		// read the bytes of the current smss, to put them back in case of an error
		byte[] currentSmssContent = null;
		try {
			currentSmssContent = Files.readAllBytes(currentSmssFile.toPath());
		} catch (IOException e) {
			classLogger.error("Failed to read the current smss file of project {}", projectId, e);
			throw new IllegalArgumentException("An error occurred reading the current project smss details", e);
		}
		try {
			// The project is closed, the smss file overwritten, and the project
			// opened again from the new file so it runs with the new values
			project.close();
			SmssFile.write(currentSmssFile.toPath(), unconcealedNewSmssContent);
			project.open(currentSmssFileLocation);
		} catch (Exception e) {
			classLogger.error("Failed to apply updated project SMSS for project {}", projectId, e);
			// reset the values
			try {
				project.close();
			} catch (IOException e1) {
				// will ignore this and try to reopen the project
				classLogger.error("Failed to close project while reverting SMSS update for project {}", projectId, e1);
			}
			// The smss bytes read before the write go back into the file and the
			// project is opened from it again; when that fails too, the error says
			// the project could not be put back in working order. A file that still
			// holds those bytes is not written again, so the project opens also when
			// the new text could not be saved, such as on a full disk
			try {
				SmssFile.write(currentSmssFile.toPath(), currentSmssContent);
				project.open(currentSmssFileLocation);
			} catch (Exception e2) {
				classLogger.error("Failed to restore original project SMSS for project {}", projectId, e2);
				throw new IllegalArgumentException(
						"A fatal error occurred and could not revert the project to an operational state. "
								+ "Detailed message = " + e2.getMessage());
			}
			throw new IllegalArgumentException(
					"An error occurred initializing the new project details. Detailed message = " + e.getMessage());
		}
		syncDisplayNameToSecurityDb(user, adminUtils, projectId, oldDisplayName, newDisplayName);

		// push to cloud
		ClusterUtil.pushProjectSmss(projectId);
		if (Utility.isNotificationDatabaseEnabled()) {
			// Adding notification
			NotificationDbUtils.createNotification(user, null, null, projectId, NotificationConstants.Type.SMSS_UPDATE,
					NotificationConstants.APP_CATALOG, NotificationConstants.Priority.MEDIUM, null, null,
					NotificationConstants.DisplaySurface.BELL);

			// Adding email notification
			EmailUtility.sendSmssUpdateEmailNotification(user, projectId, EmailUtility.RESOURCE_TYPE.PROJECT);
		}

		Map<String, Object> success = new HashMap<>();
		success.put("success", true);
		// The hash of the smss as saved, which the caller's next save sends back
		success.put(SmssEditCopy.SMSS_HASH, SmssEditCopy.read(project).getSmssHash());
		return success;
	}

	/**
	 * Saves the display name from a saved smss to the security database, where
	 * catalog listings, page headers and search read it, when the
	 * {@code PROJECT_DISPLAY_NAME} value changed and is not blank. The smss is
	 * already saved when this runs, so a failure is logged and the save still goes
	 * through.
	 *
	 * @param user           the user who saved the smss
	 * @param adminUtils     the admin utilities for an admin's save, or null for
	 *                       the owner's
	 * @param projectId      the project
	 * @param oldDisplayName the display name in the smss before the save
	 * @param newDisplayName the display name in the saved smss
	 */
	private static void syncDisplayNameToSecurityDb(User user, SecurityAdminUtils adminUtils, String projectId,
			String oldDisplayName, String newDisplayName) {
		if (newDisplayName == null || newDisplayName.isBlank() || newDisplayName.equals(oldDisplayName)) {
			return;
		}
		try {
			if (adminUtils != null) {
				adminUtils.setProjectDisplayName(projectId, newDisplayName);
			} else {
				SecurityProjectUtils.setProjectDisplayName(user, projectId, newDisplayName);
			}
		} catch (Exception e) {
			classLogger.error(
					"Saved the smss of project {} but could not save its display name to the security database",
					projectId, e);
		}
	}

	/**
	 * Runs one of the project's own reactors for a user who can view the project.
	 * The request body is a JSON object, and each of its top level keys becomes one
	 * of the reactor's inputs. The reactor runs in a temporary insight.
	 *
	 * @param request     the incoming HTTP request, with the user session and the
	 *                    JSON body
	 * @param projectId   the project
	 * @param reactorName the name of the reactor
	 * @return 200 with the output in the form a pixel call answers; 400 with the
	 *         reason when the project cannot be opened, the body cannot be read,
	 *         the project has no such reactor or the reactor fails; 401 when nobody
	 *         is signed in or the user cannot view the project
	 */
	@POST
	@Path("/runReactor/{reactorName}")
	@Produces("application/json;charset=utf-8")
	public Response runReactor(@Context HttpServletRequest request, @PathParam("projectId") String projectId,
			@PathParam("reactorName") String reactorName) {
		projectId = WebUtility.inputSanitizer(projectId);
		reactorName = WebUtility.inputSanitizer(reactorName);

		User user = null;
		String sessionId = null;
		try {
			HttpSession session = request.getSession(false);
			if (session == null) {
				throw new IllegalAccessException("User session is invalid");
			}
			sessionId = session.getId();

			user = (User) session.getAttribute(Constants.SESSION_USER);
			if (user == null) {
				throw new IllegalAccessException("User session is invalid");
			}
		} catch (IllegalAccessException e) {
			Map<String, String> errorMap = new HashMap<>();
			errorMap.put(Constants.ERROR_MESSAGE, "User session is invalid");
			return WebUtility.getResponse(errorMap, 401);
		}

		try {
			canAccessProject(user, projectId);
		} catch (IllegalAccessException e) {
			Map<String, String> errorMap = new HashMap<>();
			errorMap.put("error", e.getMessage());
			return WebUtility.getResponse(errorMap, 401);
		}

		IProject project = Utility.getProject(projectId);
		if (project == null) {
			return couldNotOpenProject(projectId);
		}
		// The reactor runs in a throwaway insight that carries the user and is
		// never added to the insight store
		String insightId = "TempInsight_" + UUID.randomUUID().toString();
		Insight insight = new Insight();
		insight.setInsightId(insightId);
		insight.setUser(user);
		// assume we have a json in the body being passed
		try {
			JsonObject jsonObject = JsonParser.parseReader(request.getReader()).getAsJsonObject();
			// Each top level key of the body becomes one of the reactor's inputs
			NounStore nounStore = NounStore.flushJsonToNounStore(jsonObject);
			IReactor reactor = project.getReactor(reactorName);
			if (reactor == null) {
				throw new IllegalArgumentException(
						"Could not find custom reactor " + reactorName + " in project " + projectId);
			}
			reactor.setNounStore(nounStore);
			reactor.setInsight(insight);

			// set in thread
			ThreadStore.setInsightId(insightId);
			ThreadStore.setSessionId(sessionId);
			ThreadStore.setUser(user);

			// run the reactor
			NounMetadata retNoun = reactor.execute();

			// generate the pixel runner output structure
			PixelRunner pixelRunner = new PixelRunner();
			pixelRunner.setInsight(insight);
			pixelRunner.addResult("", retNoun, false);
			return Response.status(200).entity(PixelStreamUtility.collectPixelData(pixelRunner, null))
					.header("Cache-Control",
							"no-store, no-cache, must-revalidate, max-age=0, post-check=0, pre-check=0")
					.header("Pragma", "no-cache").build();
		} catch (Exception e) {
			// a successful run clears the thread once its response is streamed; a
			// failure has no stream to do it
			ThreadStore.remove();
			classLogger.error("Failed to run the reactor {} of project {}", Utility.cleanLogString(reactorName),
					Utility.cleanLogString(projectId), e);
			String message = ValueUtils.isBlank(e.getMessage()) ? "An error occurred running the reactor " + reactorName
					: e.getMessage();
			return ResourceUtility.errorResponse(message, 400);
		}
	}

	/*
	 * Code below is around retrieving app assets
	 */

	/**
	 * Returns the project's own landing page, the landing.html file of its assets
	 * folder. An unchanged page answers 304 to a browser that sends its tag back.
	 *
	 * @param coreRequest the JAX-RS request, used to compare the tag
	 * @param request     the incoming HTTP request, with the user session
	 * @param projectId   the project
	 * @return 200 with the page; 304 when it is unchanged; 400 for an invalid
	 *         project id or a project that cannot be opened; 401 when the user
	 *         cannot view the project; 404 when the project has no landing page or
	 *         it cannot be read
	 */
	@GET
	@Path("/landing")
	@Produces(MediaType.TEXT_HTML)
	public Response getProjectLandingPage(@Context final Request coreRequest, @Context HttpServletRequest request,
			@PathParam("projectId") String projectId) {
		User user = null;
		// canAccessProject below also looks the id up in the PROJECT table, so only
		// the id of a known project reaches the landing page path
		projectId = WebUtility.safePathSegment(WebUtility.inputSanitizer(projectId));
		if (!WebUtility.isSafePathSegment(projectId)) {
			Map<String, String> errorMap = new HashMap<>();
			errorMap.put(Constants.ERROR_MESSAGE, "Invalid project id");
			return WebUtility.getResponse(errorMap, 400);
		}
		try {
			user = ResourceUtility.getUser(request);
		} catch (IllegalAccessException e) {
			Map<String, String> errorMap = new HashMap<>();
			errorMap.put("error", "User session is invalid");
			return WebUtility.getResponse(errorMap, 401);
		}
		try {
			canAccessProject(user, projectId);
		} catch (IllegalAccessException e) {
			Map<String, String> errorMap = new HashMap<>();
			errorMap.put("error", e.getMessage());
			return WebUtility.getResponse(errorMap, 401);
		}

		IProject project = Utility.getProject(projectId);
		if (project == null) {
			return couldNotOpenProject(projectId);
		}
		String projectName = project.getProjectName();

		String fileLocation = EngineUtility.getSpecificEngineBaseFolder(IEngine.CATALOG_TYPE.PROJECT, projectId,
				projectName) + DIR_SEPARATOR + "app_root/version/assets/landing.html";
		File file = new File(WebUtility.normalizePath(fileLocation));
		if (file != null && file.exists()) {
			try {
				String html = FileUtils.readFileToString(file, "UTF-8");

				// The tag is the hash of the page text, so a browser that sends it back
				// gets 304 Not Modified until the page changes
				EntityTag etag = new EntityTag(Integer.toString(html.hashCode()));
				ResponseBuilder builder = coreRequest.evaluatePreconditions(etag);

				// cached resource did not change
				if (builder != null) {
					return builder.build();
				}

				return Response.status(200).entity(html).tag(etag).build();
			} catch (IOException e) {
				Map<String, String> errorMap = new HashMap<>();
				errorMap.put(Constants.ERROR_MESSAGE, "Unable to load landing html file");
				return WebUtility.getResponse(errorMap, 404);
			}
		} else {
			Map<String, String> errorMap = new HashMap<>();
			errorMap.put(Constants.ERROR_MESSAGE, "No custom landing page found");
			return WebUtility.getResponse(errorMap, 404);
		}
	}

	/**
	 * Returns a file of the project's assets folder. An unchanged file answers 304
	 * to a browser that sends its tag back.
	 *
	 * @param coreRequest the JAX-RS request, used to compare the tag
	 * @param request     the incoming HTTP request, with the user session
	 * @param projectId   the project
	 * @param relPath     the path of the file inside the assets folder
	 * @return 200 with the content; 304 when it is unchanged; 400 for an invalid
	 *         project id, a project that cannot be opened or a path outside the
	 *         assets folder; 401 when the user cannot view the project; 404 when
	 *         there is no such file or it cannot be read
	 */
	@GET
	@Path("/downloadProjectAsset/{relPath}")
	@Produces({ MediaType.TEXT_HTML, MediaType.APPLICATION_OCTET_STREAM })
	public Response downloadProjectAsset(@Context final Request coreRequest, @Context HttpServletRequest request,
			@PathParam("projectId") String projectId, @PathParam("relPath") String relPath) {
		// canAccessProject below also looks the id up in the PROJECT table, so only
		// the id of a known project reaches the assets folder path. resolveWithin
		// further down keeps relPath inside that folder
		projectId = WebUtility.safePathSegment(WebUtility.inputSanitizer(projectId));
		if (!WebUtility.isSafePathSegment(projectId)) {
			Map<String, String> errorMap = new HashMap<>();
			errorMap.put(Constants.ERROR_MESSAGE, "Invalid project id");
			return WebUtility.getResponse(errorMap, 400);
		}

		User user = null;
		try {
			user = ResourceUtility.getUser(request);
		} catch (IllegalAccessException e) {
			Map<String, String> errorMap = new HashMap<>();
			errorMap.put("error", "User session is invalid");
			return WebUtility.getResponse(errorMap, 401);
		}
		try {
			canAccessProject(user, projectId);
		} catch (IllegalAccessException e) {
			Map<String, String> errorMap = new HashMap<>();
			errorMap.put("error", e.getMessage());
			return WebUtility.getResponse(errorMap, 401);
		}

		IProject project = Utility.getProject(projectId);
		if (project == null) {
			return couldNotOpenProject(projectId);
		}
		String projectName = project.getProjectName();

		String assetsRoot = EngineUtility.getSpecificEngineBaseFolder(IEngine.CATALOG_TYPE.PROJECT, projectId,
				projectName) + DIR_SEPARATOR + "app_root/version/assets";
		File file;
		try {
			file = WebUtility
					.resolveWithin(Paths.get(WebUtility.normalizePath(assetsRoot)), WebUtility.inputSanitizer(relPath))
					.toFile();
		} catch (IOException | IllegalArgumentException | SecurityException e) {
			Map<String, String> errorMap = new HashMap<>();
			errorMap.put(Constants.ERROR_MESSAGE, "Invalid asset path");
			return WebUtility.getResponse(errorMap, 400);
		}
		if (file != null && file.exists()) {
			try {
				byte[] contents = Files.readAllBytes(file.toPath());

				// The tag is the hash of the content, so a browser that sends it back gets
				// 304 Not Modified until the file changes
				EntityTag etag = new EntityTag(Integer.toString(Arrays.hashCode(contents)));
				ResponseBuilder builder = coreRequest.evaluatePreconditions(etag);

				// cached resource did not change
				if (builder != null) {
					return builder.build();
				}

				return Response.status(200).entity(contents).tag(etag).build();
			} catch (IOException e) {
				Map<String, String> errorMap = new HashMap<>();
				errorMap.put(Constants.ERROR_MESSAGE, "Unable to load file");
				return WebUtility.getResponse(errorMap, 404);
			}
		} else {
			Map<String, String> errorMap = new HashMap<>();
			errorMap.put(Constants.ERROR_MESSAGE, "No file found");
			return WebUtility.getResponse(errorMap, 404);
		}
	}

	/**
	 * Returns the logo shown around an embedded insight, which is the same for
	 * every project: the file in the images/embed folder that the EMBED_URL_LOGO
	 * setting names. An unchanged logo answers 304 to a browser that sends its tag
	 * back.
	 *
	 * @param coreRequest the JAX-RS request, used to compare the tag
	 * @param request     the incoming HTTP request, with the user session
	 * @param projectId   the project, which the user must be able to view
	 * @param insightId   the embedded insight, which does not change the logo
	 * @return 200 with the logo; 304 when it is unchanged; 400 when it cannot be
	 *         read; 401 when the user cannot view the project; 404 when no logo is
	 *         set or its file does not exist
	 */
	@GET
	@Path("/embedLogo")
	@Produces({ MediaType.TEXT_HTML, MediaType.APPLICATION_OCTET_STREAM })
	public Response getEmbedUrl(@Context final Request coreRequest, @Context HttpServletRequest request,
			@PathParam("projectId") String projectId, @QueryParam("insightId") String insightId) {

		projectId = WebUtility.inputSanitizer(projectId);
		insightId = WebUtility.inputSanitizer(insightId);

		User user = null;
		try {
			user = ResourceUtility.getUser(request);
		} catch (IllegalAccessException e) {
			Map<String, String> errorMap = new HashMap<>();
			errorMap.put("error", "User session is invalid");
			return WebUtility.getResponse(errorMap, 401);
		}
		try {
			canAccessProject(user, projectId);
		} catch (IllegalAccessException e) {
			Map<String, String> errorMap = new HashMap<>();
			errorMap.put("error", e.getMessage());
			return WebUtility.getResponse(errorMap, 401);
		}

		// TODO: ALLOW APP SPECIFIC EMBED IMAGES
		// TODO: ALLOW INSIGHT SPECIFIC EMBED IMAGES

		String embedLogo = getEmbedLogo();
		if (ProjectResource.noLogo) {
			Map<String, String> errorMap = new HashMap<>();
			errorMap.put("error", "no default logo");
			return WebUtility.getResponse(errorMap, 404);
		}

		File file = new File(embedLogo);
		if (file != null && file.exists()) {
			try {
				byte[] contents = Files.readAllBytes(file.toPath());

				// The tag is the hash of the content, so a browser that sends it back gets
				// 304 Not Modified until the file changes
				EntityTag etag = new EntityTag(Integer.toString(Arrays.hashCode(contents)));
				ResponseBuilder builder = coreRequest.evaluatePreconditions(etag);

				// cached resource did not change
				if (builder != null) {
					return builder.build();
				}

				String mimeType = Files.probeContentType(file.toPath());
				return Response.status(200).entity(contents).type(mimeType).tag(etag).build();
			} catch (IOException e) {
				Map<String, String> errorMap = new HashMap<>();
				errorMap.put(Constants.ERROR_MESSAGE, "Unable to load file");
				return WebUtility.getResponse(errorMap, 400);
			}
		} else {
			Map<String, String> errorMap = new HashMap<>();
			errorMap.put(Constants.ERROR_MESSAGE, "Default logo file not found");
			return WebUtility.getResponse(errorMap, 404);
		}
	}

	/**
	 * Returns the path of the logo for embedded insights and records in
	 * {@code noLogo} whether one is set.
	 *
	 * @return the path of the logo file, or NONE when no logo is set
	 */
	private static String getEmbedLogo() {
		// The path is worked out on the first call and kept in static fields; an
		// unset EMBED_URL_LOGO setting or NONE means there is no logo
		if (ProjectResource.defaultEmbedLogo == null) {
			String embedFileName = Utility.getDIHelperProperty(Constants.EMBED_URL_LOGO);
			if (embedFileName == null || embedFileName.equalsIgnoreCase("NONE")) {
				ProjectResource.noLogo = true;
				ProjectResource.defaultEmbedLogo = "NONE";
			} else {
				String baseFolder = Utility.getBaseFolder();
				String embedFolder = baseFolder + DIR_SEPARATOR + "images" + DIR_SEPARATOR + "embed";
				ProjectResource.defaultEmbedLogo = embedFolder + DIR_SEPARATOR + embedFileName;
				ProjectResource.noLogo = false;
			}
		}
		return ProjectResource.defaultEmbedLogo;
	}

	///////////////////////////////////////////////////////////////////////////////////////////////////////
	///////////////////////////////////////////////////////////////////////////////////////////////////////
	///////////////////////////////////////////////////////////////////////////////////////////////////////
	///////////////////////////////////////////////////////////////////////////////////////////////////////
	///////////////////////////////////////////////////////////////////////////////////////////////////////

	/*
	 * Code below is around app images and insight images
	 */

	/**
	 * Replace this project's catalog image with one multipart file named
	 * {@code file}. Requires edit permission; accepts PNG, JPEG, or GIF up to 10
	 * MiB.
	 */
	@POST
	@Path("/image/upload")
	@Consumes(MediaType.MULTIPART_FORM_DATA)
	@Produces(MediaType.APPLICATION_JSON)
	public Response uploadImage(@Context ServletContext context, @Context HttpServletRequest request,
			@PathParam("projectId") String projectId) {
		return CatalogImageUploader.upload(context, request, projectId, true);
	}

	/** Alias matching the existing project image download route. */
	@POST
	@Path("/projectImage/upload")
	@Consumes(MediaType.MULTIPART_FORM_DATA)
	@Produces(MediaType.APPLICATION_JSON)
	public Response uploadProjectImage(@Context ServletContext context, @Context HttpServletRequest request,
			@PathParam("projectId") String projectId) {
		return uploadImage(context, request, projectId);
	}

	/**
	 * Downloads the uploaded image or stock artwork for the optional light/dark
	 * theme.
	 */
	@GET
	@Path("/projectImage/download")
	@Produces({ "image/png", "image/jpeg", "image/gif", "image/webp", "image/svg+xml",
			MediaType.APPLICATION_OCTET_STREAM })
	public Response downloadProjectImage(@Context final Request coreRequest, @Context HttpServletRequest request,
			@PathParam("projectId") String projectId) {
		// canAccessOrDiscoverableProject below also looks the id up in the PROJECT
		// table, so only the id of a known project reaches the image path
		projectId = WebUtility.safePathSegment(WebUtility.inputSanitizer(projectId));
		if (!WebUtility.isSafePathSegment(projectId)) {
			Map<String, String> errorMap = new HashMap<>();
			errorMap.put(Constants.ERROR_MESSAGE, "Invalid project id");
			return WebUtility.getResponse(errorMap, 400);
		}

		User user = null;
		try {
			user = ResourceUtility.getUser(request);
		} catch (IllegalAccessException e) {
			Map<String, String> errorMap = new HashMap<>();
			errorMap.put("error", "User session is invalid");
			return WebUtility.getResponse(errorMap, 401);
		}
		try {
			canAccessOrDiscoverableProject(user, projectId);
		} catch (IllegalAccessException e) {
			Map<String, String> errorMap = new HashMap<>();
			errorMap.put("error", e.getMessage());
			return WebUtility.getResponse(errorMap, 401);
		}

		String imageTheme = request.getParameter("theme");
		// Instance-managed projects have one consistent badge in every storage mode.
		File exportFile = DefaultImageGeneratorUtil.getSystemProjectImage(projectId, imageTheme);
		// Otherwise CouchDB serves the image when it is on; a CouchDB failure is
		// logged and the image is looked for on disk instead
		if (exportFile == null && CouchUtil.COUCH_ENABLED) {
			try {
				Map<String, String> selectors = new HashMap<>();
				selectors.put(CouchUtil.PROJECT, projectId);
				return CatalogImageResponse.withBrowserCache(coreRequest,
						CouchUtil.download(CouchUtil.PROJECT, selectors, imageTheme));
			} catch (CouchException e) {
				classLogger.error("Failed to download project image from CouchDB for project {}", projectId, e);
			}
		}

		if (exportFile == null) {
			try {
				exportFile = getProjectImageFile(projectId, imageTheme);
			} catch (Exception e) {
				classLogger.error("Failed to resolve project image file for project {}", projectId, e);
			}
		}
		if (exportFile != null && exportFile.exists()) {
			String exportName = projectId + "_Image." + FilenameUtils.getExtension(exportFile.getAbsolutePath());
			// The tag changes whenever the file is replaced, since it joins the
			// file's path, last change time and size
			EntityTag etag = new EntityTag(Integer.toHexString(exportFile.getAbsolutePath().hashCode()) + "-"
					+ exportFile.lastModified() + "-" + exportFile.length());
			return CatalogImageResponse.withBrowserCache(coreRequest, Response.ok(exportFile)
					.header("Content-Disposition", WebUtility.responseHeaderValue("attachment; filename=" + exportName))
					.tag(etag).build());
		} else {
			Map<String, String> errorMap = new HashMap<>();
			errorMap.put(Constants.ERROR_MESSAGE, "error sending image file");
			return WebUtility.getResponse(errorMap, 400);
		}
	}

	/**
	 * Finds the project's image, with the stock image in its default theme when the
	 * project has none of its own.
	 *
	 * @param projectId the project
	 * @return the image file
	 * @throws Exception when the image cannot be read from cloud storage or the
	 *                   project cannot be opened
	 */
	protected File getProjectImageFile(String projectId) throws Exception {
		return getProjectImageFile(projectId, null);
	}

	/**
	 * Finds the project's image: on a cluster in cloud storage, otherwise in the
	 * project's version folder. A project without an image of its own gets the
	 * shared stock image in the theme; an uploaded image is the same in every
	 * theme.
	 *
	 * @param projectId the project
	 * @param theme     light or dark, or null for the default theme
	 * @return the image file
	 * @throws Exception when the image cannot be read from cloud storage or the
	 *                   project cannot be opened
	 */
	protected File getProjectImageFile(String projectId, String theme) throws Exception {
		if (ClusterUtil.IS_CLUSTER) {
			return ClusterUtil.getEngineAndProjectImage(projectId, IEngine.CATALOG_TYPE.PROJECT, theme);
		}
		projectId = WebUtility.inputSanitizer(projectId);

		IProject project = Utility.getProject(projectId);
		if (project == null) {
			throw new IllegalArgumentException("Project " + projectId + " could not be opened");
		}
		String projectName = project.getProjectName();
		String fileLocation = EngineUtility.getSpecificEngineVersionFolder(IEngine.CATALOG_TYPE.PROJECT, projectId,
				projectName);
		File f = findImageFile(fileLocation);
		if (f != null) {
			return f;
		}
		// Resolve the shared stock file without creating a project asset.
		return DefaultImageGeneratorUtil.getStockImageForPath(fileLocation + DIR_SEPARATOR + "image.png", theme);
	}

	/**
	 * Downloads the image of a saved insight, or the one saved for a set of its
	 * parameters. It comes from CouchDB when that is enabled, otherwise from the
	 * project's version folder, with the stock image for an insight that has none.
	 *
	 * @param coreRequest the JAX-RS request, used to compare the tag
	 * @param request     the incoming HTTP request, with the user session
	 * @param projectId   the project of the insight
	 * @param id          the id the insight is saved with
	 * @param params      the parameters the image was saved for; missing, empty or
	 *                    undefined for the insight's own image
	 * @return 200 with the image; 304 when it is unchanged; 400 for an invalid
	 *         project or insight id or a project that cannot be opened; 401 when
	 *         the user cannot view the insight; 404 when no image can be sent
	 */
	@GET
	@Path("/insightImage/download")
	@Produces({ "image/png", "image/jpeg", "image/gif", "image/webp", "image/svg+xml",
			MediaType.APPLICATION_OCTET_STREAM })
	public Response downloadInsightImage(@Context final Request coreRequest, @Context HttpServletRequest request,
			@PathParam("projectId") String projectId, @QueryParam("rdbmsId") String id,
			@QueryParam("params") String params) {

		// canAccessInsight below also looks both ids up together in the INSIGHT table,
		// so only the ids of a known insight reach the image path. resolveWithin in
		// getInsightImageFile keeps params inside the version folder
		projectId = WebUtility.safePathSegment(WebUtility.inputSanitizer(projectId));
		id = WebUtility.safePathSegment(WebUtility.inputSanitizer(id));
		params = WebUtility.inputSanitizer(params);
		if (!WebUtility.isSafePathSegment(projectId) || !WebUtility.isSafePathSegment(id)) {
			Map<String, String> errorMap = new HashMap<>();
			errorMap.put(Constants.ERROR_MESSAGE, "Invalid project or insight id");
			return WebUtility.getResponse(errorMap, 400);
		}

		User user = null;
		try {
			user = ResourceUtility.getUser(request);
		} catch (IllegalAccessException e) {
			Map<String, String> errorMap = new HashMap<>();
			errorMap.put("error", "User session is invalid");
			return WebUtility.getResponse(errorMap, 401);
		}
		try {
			canAccessInsight(user, projectId, id);
		} catch (IllegalAccessException e) {
			Map<String, String> errorMap = new HashMap<>();
			errorMap.put("error", e.getMessage());
			return WebUtility.getResponse(errorMap, 401);
		}

		// CouchDB serves the image when it is on; a CouchDB failure is logged and
		// the image is looked for on disk instead
		if (CouchUtil.COUCH_ENABLED) {
			try {
				Map<String, String> selectors = new HashMap<>();
				selectors.put(CouchUtil.INSIGHT, id);
				selectors.put(CouchUtil.PROJECT, projectId);
				return CatalogImageResponse.withContentType(CouchUtil.download(CouchUtil.INSIGHT, selectors));
			} catch (CouchException e) {
				classLogger.error("Failed to download insight image from CouchDB for project {} and insight {}",
						projectId, id, e);
			}
		}

		IProject project = Utility.getProject(projectId);
		if (project == null) {
			return couldNotOpenProject(projectId);
		}
		File exportFile = getInsightImageFile(project, projectId, id, params);
		if (exportFile != null && exportFile.exists()) {
			String exportName = projectId + "_Image." + FilenameUtils.getExtension(exportFile.getAbsolutePath());
			EntityTag etag = new EntityTag("image-v2-" + exportFile.lastModified());
			ResponseBuilder builder = coreRequest.evaluatePreconditions(etag);

			// cached resource did not change
			if (builder != null) {
				return builder.build();
			}

			return CatalogImageResponse.withContentType(Response.ok(exportFile)
					.header("Content-Disposition", WebUtility.responseHeaderValue("attachment; filename=" + exportName))
					.tag(etag).build());
		} else {
			Map<String, String> errorMap = new HashMap<>();
			errorMap.put(Constants.ERROR_MESSAGE, "Error sending image file");
			return WebUtility.getResponse(errorMap, 404);
		}
	}

	/**
	 * Finds the image of an insight in the project's version folder: the one saved
	 * for the given parameters, or the insight's own when there are none.
	 *
	 * @param project   the project of the insight
	 * @param projectId the id of that project
	 * @param id        the id the insight is saved with
	 * @param params    the parameters the image was saved for; null, empty or
	 *                  undefined for the insight's own image
	 * @return the image file, the stock image when the insight has none, or null
	 *         when the path is not one inside the version folder
	 */
	private File getInsightImageFile(IProject project, String projectId, String id, String params) {
		String projectName = project.getProjectName();

		String versionFolder = AssetUtility.getProjectVersionFolder(projectName, projectId);
		String fileLocation;
		try {
			java.nio.file.Path versionRoot = Paths.get(WebUtility.normalizePath(versionFolder));
			// Params, URL encoded into one folder name, pick the image saved for
			// them; no params, an empty value or the text undefined, pick the
			// insight's own folder
			if (params != null && !params.isEmpty() && !params.equals("undefined")) {
				String encodedParams = Utility.encodeURIComponent(params);
				fileLocation = WebUtility
						.resolveWithin(versionRoot, id + DIR_SEPARATOR + "params" + DIR_SEPARATOR + encodedParams)
						.toString();
			} else {
				fileLocation = WebUtility.resolveWithin(versionRoot, id).toString();
			}
		} catch (IOException | IllegalArgumentException | SecurityException e) {
			return null;
		}
		File f = findImageFile(fileLocation);
		if (f != null && f.exists()) {
			return f;
		}
		// return stock image
		return AbstractSecurityUtils.getStockImage(projectId, id);
	}

	/////////////////////////////////////////////////////////////////

	/*
	 * Image utility methods
	 */

	/**
	 * Finds an image in a folder: a file named image with the extension png, jpeg,
	 * jpg, gif or svg.
	 *
	 * @param baseDir the folder to look in
	 * @return the image file, or null when the folder is null, does not exist or
	 *         has no image
	 */
	private File findImageFile(String baseDir) {
		if (baseDir == null) {
			return null;
		}
		List<String> extensions = new Vector<>();
		extensions.add("image.png");
		extensions.add("image.jpeg");
		extensions.add("image.jpg");
		extensions.add("image.gif");
		extensions.add("image.svg");
		FileFilter imageExtensionFilter = new WildcardFileFilter(extensions);
		File baseFolder = new File(WebUtility.normalizePath(baseDir));
		File[] imageFiles = baseFolder.listFiles(imageExtensionFilter);
		// Any one of the image files, in the order the file system lists them
		if (imageFiles != null && imageFiles.length > 0) {
			return imageFiles[0];
		}
		return null;
	}

	/**
	 * Runs the SQL in the {@code sql} query parameter on an insight and answers the
	 * result serialized, as {@link #runJdbcSqlAsBinary} does.
	 *
	 * @param projectId       the project of a saved insight, or session for an
	 *                        insight already open
	 * @param insightId       the saved insight's id, or the open insight's id
	 * @param sql             the SQL to run
	 * @param open            true to open the saved insight first
	 * @param request         the request
	 * @param resourceContext where NameServer is read from to open the insight
	 * @return the serialized result, or a serialized message when it cannot run
	 */
	@GET
	@Path("/jdbc")
	@Produces(MediaType.APPLICATION_OCTET_STREAM)
	public StreamingOutput getJDBCOutput(@PathParam("projectId") String projectId,
			@QueryParam("insightId") String insightId, @QueryParam("sql") String sql, @QueryParam("open") String open,
			@Context HttpServletRequest request, @Context ResourceContext resourceContext) {
		return runJdbcSqlAsBinary(projectId, insightId, sql, open, request, resourceContext);
	}

	/**
	 * Runs the SQL sent as the request body on an insight and answers the result
	 * serialized, as {@link #runJdbcSqlAsBinary} does.
	 *
	 * @param projectId       the project of a saved insight, or session for an
	 *                        insight already open
	 * @param insightId       the saved insight's id, or the open insight's id
	 * @param open            true to open the saved insight first
	 * @param request         the request
	 * @param resourceContext where NameServer is read from to open the insight
	 * @param sql             the SQL to run, the whole request body
	 * @return the serialized result, or a serialized message when it cannot run
	 */
	@POST
	@Path("/jdbc")
	@Produces(MediaType.APPLICATION_OCTET_STREAM)
	public StreamingOutput postJDBCOutput(@PathParam("projectId") String projectId,
			@QueryParam("insightId") String insightId, @QueryParam("open") String open,
			@Context HttpServletRequest request, @Context ResourceContext resourceContext, String sql) {
		return runJdbcSqlAsBinary(projectId, insightId, sql, open, request, resourceContext);
	}

	/**
	 * Runs SQL on an insight and answers the result serialized. A table prefix in
	 * the SQL that names the project, or the saved insight, is stripped. With
	 * open=true and a project id the saved insight is opened in a new insight
	 * first; otherwise the insight is one already open, found in the insight store
	 * by its id.
	 *
	 * @param projectId       the project of a saved insight, or session (or null)
	 *                        for an insight already open
	 * @param insightId       the saved insight's id, or the open insight's id
	 * @param sql             the SQL to run
	 * @param open            true to open the saved insight first
	 * @param request         the request
	 * @param resourceContext where NameServer is read from to open the insight
	 * @return the serialized result, or a serialized message when it cannot run
	 */
	private StreamingOutput runJdbcSqlAsBinary(String projectId, String insightId, String sql, String open,
			HttpServletRequest request, ResourceContext resourceContext) {
		projectId = WebUtility.inputSanitizer(projectId);
		insightId = WebUtility.inputSanitizer(insightId);

		if (projectId == null) {
			projectId = "session";
		}
		// get the insight from the session
		HttpSession session = request.getSession();
		if (session == null) {
			return WebUtility.getBinarySO("You are not authorized");
		}
		if (ValueUtils.isBlank(sql)) {
			return WebUtility.getBinarySO("No SQL to run");
		}

		// try to clean up project
		// this will never be different between
		// new insight and exisitng insight
		sql = tryReplacements(sql, projectId);

		// Only open=true with a project id opens the saved insight first; otherwise
		// the insight is one already open, found in the insight store by its id
		boolean firstTime = !projectId.equalsIgnoreCase("session") && (open != null && open.equalsIgnoreCase("true"));

		// first time
		if (firstTime) {
			// replace all instances of a prefixed project or insight with
			// what was passed in since it is the true rdbms values
			sql = tryReplacements(sql, insightId);

			try {
				insightId = openSavedInsight(projectId, insightId, request, resourceContext);
			} catch (IllegalArgumentException e) {
				return WebUtility.getBinarySO(e.getMessage());
			}
		}
		// now we have the insight id.. execute
		Insight insight = ResourceUtility.getCallerInsight(insightId,
				(User) session.getAttribute(Constants.SESSION_USER));
		if (insight == null) {
			return WebUtility.getBinarySO("No such insight");
		}
		if (!firstTime) {
			// replace but use the insight id of the actual insight rdbms id
			sql = tryReplacements(sql, insight.getRdbmsId());
		}

		// do the bifurcation here in terms of sql vs. pixel
		try {
			Object output = insight.query(sql, null);
			// add the instance so it can refer going forward
			if (output instanceof Map) {
				((Map) output).put("INSIGHT_INSTANCE", insightId);
			}

			if (output == null) {
				return WebUtility.getBinarySO("Unable to generate output from sql: " + sql);
			}

			return WebUtility.getBinarySO(output);
		} catch (Exception e) {
			classLogger.error("Failed to run the SQL for JDBC output for project {} and insight {}",
					Utility.cleanLogString(projectId), Utility.cleanLogString(insightId), e);
			return WebUtility.getBinarySO("Unable to generate output from sql: " + sql);
		}
	}

	/**
	 * Opens a saved insight in a new insight for a jdbc endpoint. OpenInsight runs
	 * as a pixel through NameServer, and the id of the insight it opened is read
	 * from the pixel's output.
	 *
	 * @param projectId       the project of the insight
	 * @param insightId       the id the insight is saved with
	 * @param request         the request, whose user opens the insight
	 * @param resourceContext where NameServer is read from
	 * @return the id of the open insight
	 * @throws IllegalArgumentException when the insight cannot be opened, with the
	 *                                  reason the pixel gives
	 */
	private String openSavedInsight(String projectId, String insightId, HttpServletRequest request,
			ResourceContext resourceContext) {
		NameServer server = resourceContext.getResource(NameServer.class);
		OverrideParametersServletRequest requestWrapper = new OverrideParametersServletRequest(request);
		Map<String, String> paramMap = new HashMap<>();

		String pixel = "META | OpenInsight(project=[" + PixelUtility.toPixelJson(projectId) + "], id=["
				+ PixelUtility.toPixelJson(insightId) + "], additionalPixels=[\"ReadInsightTheme();\"]);";
		paramMap.put("insightId", "new");
		paramMap.put("expression", pixel);
		requestWrapper.setParameters(paramMap);
		classLogger.info("Executing open insight - jdbc");
		Response resp = server.runPixelSync(requestWrapper);
		classLogger.info("Done executing open insight - jdbc");

		StreamingOutput utility = (StreamingOutput) resp.getEntity();
		try (ByteArrayOutputStream output = new ByteArrayOutputStream()) {
			utility.write(output);
			String s = new String(output.toByteArray());
			JSONObject pixelReturn = new JSONObject(s).getJSONArray("pixelReturn").getJSONObject(0);
			classLogger.info("Done flushing open insight data to JSON");
			JSONObject opened = pixelReturn.optJSONObject("output");
			if (opened == null) {
				// the output of a pixel that fails is its message
				throw new IllegalArgumentException("Unable to open the insight: " + pixelReturn.opt("output"));
			}
			return opened.getJSONObject("insightData").getString("insightID");
		} catch (WebApplicationException | IOException | JSONException e) {
			classLogger.error("Failed to process OpenInsight response for a jdbc call for project {} and insight {}",
					Utility.cleanLogString(projectId), Utility.cleanLogString(insightId), e);
			throw new IllegalArgumentException("Unable to open the insight", e);
		}
	}

	/**
	 * Removes an id used as a table prefix from the SQL, in the forms a client may
	 * write it.
	 *
	 * @param str  the SQL
	 * @param find the id of a project or insight, or null for an insight that was
	 *             never saved
	 * @return the SQL without the prefix, or as it was when it has none
	 */
	private String tryReplacements(String str, String find) {
		if (find == null) {
			return str;
		}
		// Strips every copy of the first of these prefixes found in the SQL, each
		// followed by a dot: the id, the id with dashes as underscores, either one
		// in double quotes, or the underscore form in escaped double quotes
		if (str.contains(find + ".")) {
			str = str.replace(find + ".", "");
		} else if (str.contains(find.replace("-", "_") + ".")) {
			str = str.replace(find.replace("-", "_") + ".", "");
		} else if (str.contains("\"" + find + "\".")) {
			str = str.replace("\"" + find + "\".", "");
		} else if (str.contains("\"" + find.replace("-", "_") + "\".")) {
			str = str.replace("\"" + find.replace("-", "_") + "\".", "");
		} else if (str.contains("\\\"" + find.replace("-", "_") + "\\\".")) {
			str = str.replace("\\\"" + find.replace("-", "_") + "\\\".", "");
		}
		return str;
	}

	/**
	 * Runs the SQL in the {@code sql} query parameter on an insight's frame and
	 * answers the result as JSON, as {@link #runJdbcSqlAsJson} does.
	 *
	 * @param projectId       the project of a saved insight, or session for an
	 *                        insight already open
	 * @param insightId       the saved insight's id, or the open insight's id
	 * @param sql             the SQL to run
	 * @param request         the request
	 * @param resourceContext where NameServer is read from to open the insight
	 * @return the result as JSON, or a message when it cannot run
	 */
	@GET
	@Path("/jdbc_json")
	@Produces(MediaType.APPLICATION_JSON)
	public StreamingOutput getJDBCJsonOutput(@PathParam("projectId") String projectId,
			@QueryParam("insightId") String insightId, @QueryParam("sql") String sql,
			@Context HttpServletRequest request, @Context ResourceContext resourceContext) {
		return runJdbcSqlAsJson(projectId, insightId, sql, request, resourceContext);
	}

	/**
	 * Runs the SQL sent as the request body on an insight's frame and answers the
	 * result as JSON, as {@link #runJdbcSqlAsJson} does.
	 *
	 * @param projectId       the project of a saved insight, or session for an
	 *                        insight already open
	 * @param insightId       the saved insight's id, or the open insight's id
	 * @param request         the request
	 * @param resourceContext where NameServer is read from to open the insight
	 * @param sql             the SQL to run, the whole request body
	 * @return the result as JSON, or a message when it cannot run
	 */
	@POST
	@Path("/jdbc_json")
	@Produces(MediaType.APPLICATION_JSON)
	public StreamingOutput postJDBCJsonOutput(@PathParam("projectId") String projectId,
			@QueryParam("insightId") String insightId, @Context HttpServletRequest request,
			@Context ResourceContext resourceContext, String sql) {
		return runJdbcSqlAsJson(projectId, insightId, sql, request, resourceContext);
	}

	/**
	 * Runs SQL on one of an insight's frames, picked by {@link #frameToQuery}, and
	 * answers the result as JSON. With a project id the saved insight is opened in
	 * a new insight on every call; otherwise the insight is one already open, found
	 * in the insight store by its id.
	 *
	 * @param projectId       the project of a saved insight, or session (or null)
	 *                        for an insight already open
	 * @param insightId       the saved insight's id, or the open insight's id
	 * @param sql             the SQL to run
	 * @param request         the request
	 * @param resourceContext where NameServer is read from to open the insight
	 * @return the result as JSON, or a message when it cannot run
	 */
	private StreamingOutput runJdbcSqlAsJson(String projectId, String insightId, String sql, HttpServletRequest request,
			ResourceContext resourceContext) {
		projectId = WebUtility.inputSanitizer(projectId);
		insightId = WebUtility.inputSanitizer(insightId);

		if (projectId == null) {
			projectId = "session";
		}
		// get the insight from the session
		HttpSession session = request.getSession();
		if (session == null) {
			return WebUtility.getSO("You are not authorized");
		}

		if (ValueUtils.isBlank(sql)) {
			return WebUtility.getSO("No SQL to run");
		}

		// With a project id the saved insight is opened in a new insight on every
		// call, and the new id replaces the one sent; without one, the insight is
		// one already open, found in the insight store by its id
		if (!projectId.equalsIgnoreCase("session")) {
			try {
				insightId = openSavedInsight(projectId, insightId, request, resourceContext);
			} catch (IllegalArgumentException e) {
				return WebUtility.getSO(e.getMessage());
			}
		}
		Insight insight = ResourceUtility.getCallerInsight(insightId,
				(User) session.getAttribute(Constants.SESSION_USER));
		if (insight == null) {
			return WebUtility.getSO("No such insight");
		}
		List<String> allFrames = insight.getVarStore().getFrameKeysCopy();
		if (allFrames.isEmpty()) {
			return WebUtility.getSO("The insight has no frame to query");
		}
		try {
			Object output = insight.query(sql, frameToQuery(sql, allFrames));

			// add the instance so it can refer going forward
			if (output instanceof Map) {
				((Map) output).put("INSIGHT_INSTANCE", insightId);
				((Map) output).remove("types");
			}
			if (output == null) {
				return WebUtility.getSO("Unable to generate output from sql: " + sql);
			}
			return WebUtility.getSO(output);
		} catch (Exception e) {
			classLogger.error("Failed to run the SQL for JDBC JSON output for project {} and insight {}",
					Utility.cleanLogString(projectId), Utility.cleanLogString(insightId), e);
			return WebUtility.getSO("Unable to generate output from sql: " + sql);
		}
	}

	/**
	 * Runs the SQL in the {@code sql} query parameter on an insight's frame and
	 * streams the result as CSV, as {@link #runJdbcSqlAsCsv} does.
	 *
	 * @param projectId       the project of a saved insight, or session for an
	 *                        insight already open
	 * @param insightId       the saved insight's id, or the open insight's id
	 * @param sql             the SQL to run
	 * @param request         the request
	 * @param resourceContext where NameServer is read from to open the insight
	 * @return the result as CSV, or a message when it cannot run
	 */
	@GET
	@Path("/jdbc_csv")
	@Produces(MediaType.TEXT_PLAIN + ";charset=utf-8")
	public StreamingOutput getJDBCCSVOutput(@PathParam("projectId") String projectId,
			@QueryParam("insightId") String insightId, @QueryParam("sql") String sql,
			@Context HttpServletRequest request, @Context ResourceContext resourceContext) {
		return runJdbcSqlAsCsv(projectId, insightId, sql, request, resourceContext);
	}

	/**
	 * Runs the SQL sent as the request body on an insight's frame and streams the
	 * result as CSV, as {@link #runJdbcSqlAsCsv} does.
	 *
	 * @param projectId       the project of a saved insight, or session for an
	 *                        insight already open
	 * @param insightId       the saved insight's id, or the open insight's id
	 * @param request         the request
	 * @param resourceContext where NameServer is read from to open the insight
	 * @param sql             the SQL to run, the whole request body
	 * @return the result as CSV, or a message when it cannot run
	 */
	@POST
	@Path("/jdbc_csv")
	@Produces(MediaType.TEXT_PLAIN + ";charset=utf-8")
	public StreamingOutput postJDBCCSVOutput(@PathParam("projectId") String projectId,
			@QueryParam("insightId") String insightId, @Context HttpServletRequest request,
			@Context ResourceContext resourceContext, String sql) {
		return runJdbcSqlAsCsv(projectId, insightId, sql, request, resourceContext);
	}

	/**
	 * Runs SQL on one of an insight's frames, picked by {@link #frameToQuery}, and
	 * streams the CSV file the insight writes to its cache folder. The saved
	 * insight is opened as {@link #runJdbcSqlAsJson} opens it.
	 *
	 * @param projectId       the project of a saved insight, or session (or null)
	 *                        for an insight already open
	 * @param insightId       the saved insight's id, or the open insight's id
	 * @param sql             the SQL to run
	 * @param request         the request
	 * @param resourceContext where NameServer is read from to open the insight
	 * @return the result as CSV, or a message when it cannot run
	 */
	private StreamingOutput runJdbcSqlAsCsv(String projectId, String insightId, String sql, HttpServletRequest request,
			ResourceContext resourceContext) {
		projectId = WebUtility.inputSanitizer(projectId);
		insightId = WebUtility.inputSanitizer(insightId);

		if (projectId == null) {
			projectId = "session";
		}
		// get the insight from the session
		HttpSession session = request.getSession();
		if (session == null) {
			return WebUtility.getSO("You are not authorized");
		}

		if (ValueUtils.isBlank(sql)) {
			return WebUtility.getSO("No SQL to run");
		}

		// With a project id the saved insight is opened in a new insight on every
		// call, as in runJdbcSqlAsJson
		if (!projectId.equalsIgnoreCase("session")) {
			try {
				insightId = openSavedInsight(projectId, insightId, request, resourceContext);
			} catch (IllegalArgumentException e) {
				return WebUtility.getSO(e.getMessage());
			}
		}

		Insight insight = ResourceUtility.getCallerInsight(insightId,
				(User) session.getAttribute(Constants.SESSION_USER));
		if (insight == null) {
			return WebUtility.getSO("No such insight");
		}
		List<String> allFrames = insight.getVarStore().getFrameKeysCopy();
		if (allFrames.isEmpty()) {
			return WebUtility.getSO("The insight has no frame to query");
		}
		try {
			Object output = insight.queryCSV(sql, frameToQuery(sql, allFrames));

			if (output == null) {
				return WebUtility.getSO("Unable to generate output from sql: " + sql);
			}
			// The output is read as the path of a CSV file, which is streamed only
			// when it is a regular file inside the insight cache folder; getSOFile
			// deletes it once streamed
			java.nio.file.Path cacheRoot = Paths.get(Utility.getInsightCacheDir()).toRealPath();
			java.nio.file.Path outputPath = Paths.get(output.toString());
			java.nio.file.Path csvPath = (outputPath.isAbsolute() ? outputPath : cacheRoot.resolve(outputPath))
					.toRealPath();
			if (!csvPath.startsWith(cacheRoot) || !Files.isRegularFile(csvPath)) {
				return WebUtility.getSO("Unable to generate output from sql: " + sql);
			}
			return WebUtility.getSOFile(csvPath.toString());

		} catch (Exception e) {
			classLogger.error("Failed to run the SQL for JDBC CSV output for project {} and insight {}",
					Utility.cleanLogString(projectId), Utility.cleanLogString(insightId), e);
			return WebUtility.getSO("Unable to generate output from sql: " + sql);
		}
	}

	/**
	 * Picks the frame a jdbc endpoint runs its SQL on. An insight with one frame
	 * uses it. With several, the first table after a FROM that names one of them
	 * picks it, in the frame's own casing; otherwise the insight's current frame is
	 * used.
	 *
	 * @param sql    the SQL sent to the endpoint
	 * @param frames the names of the insight's frames, at least one
	 * @return the frame name, or null for the insight's current frame
	 */
	private static String frameToQuery(String sql, List<String> frames) {
		if (frames.size() == 1) {
			return frames.get(0);
		}
		Matcher matcher = FROM_TABLE.matcher(sql);
		while (matcher.find()) {
			String table = matcher.group(1);
			for (String frameName : frames) {
				if (table.equalsIgnoreCase(frameName)) {
					return frameName;
				}
			}
		}
		return null;
	}

}
