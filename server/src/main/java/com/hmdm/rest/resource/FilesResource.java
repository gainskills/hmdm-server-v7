/*
 *
 * Headwind MDM: Open Source Android MDM Software
 * https://h-mdm.com
 *
 * Copyright (C) 2019 Headwind Solutions LLC (https://h-mdm.com)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *       http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 */

package com.hmdm.rest.resource;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import jakarta.inject.Named;

import com.hmdm.notification.PushService;
import com.hmdm.persistence.*;
import com.hmdm.persistence.domain.*;
import com.hmdm.rest.json.*;
import com.hmdm.rest.json.view.FileView;
import com.hmdm.util.APKFileAnalyzer;
import com.hmdm.util.StringUtil;
import org.apache.commons.io.FileUtils;
import org.apache.ibatis.exceptions.PersistenceException;
import org.glassfish.jersey.media.multipart.ContentDisposition;
import org.glassfish.jersey.media.multipart.FormDataContentDisposition;
import org.glassfish.jersey.media.multipart.FormDataParam;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Date;
import java.util.LinkedList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.StreamingOutput;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.hmdm.security.SecurityContext;
import com.hmdm.security.SecurityException;
import com.hmdm.util.FileExistsException;
import com.hmdm.util.FileUtil;

@Tag(name = "Files")
@SecurityRequirement(name = "Bearer Token")
@Singleton
@Path("/private/web-ui-files")
public class FilesResource {
    private static final Logger logger = LoggerFactory.getLogger(FilesResource.class);

    private String filesDirectory;
    private String baseUrl;
    private File baseDirectory;
    private CustomerDAO customerDAO;
    private UnsecureDAO unsecureDAO;
    private ApplicationDAO applicationDAO;
    private ConfigurationDAO configurationDAO;
    private UploadedFileDAO uploadedFileDAO;
    private APKFileAnalyzer apkFileAnalyzer;
    private ConfigurationFileDAO configurationFileDAO;
    private IconDAO iconDAO;
    private PushService pushService;

    /**
     * <p>A constructor required by Swagger.</p>
     */
    public FilesResource() {
    }

    @Inject
    public FilesResource(@Named("files.directory") String filesDirectory,
                         @Named("base.url") String baseUrl,
                         CustomerDAO customerDAO,
                         UnsecureDAO unsecureDAO,
                         ApplicationDAO applicationDAO,
                         ConfigurationDAO configurationDAO,
                         UploadedFileDAO uploadedFileDAO,
                         APKFileAnalyzer apkFileAnalyzer,
                         ConfigurationFileDAO configurationFileDAO,
                         IconDAO iconDAO,
                         PushService pushService) {
        this.filesDirectory = filesDirectory;
        this.baseDirectory = new File(filesDirectory);
        this.customerDAO = customerDAO;
        this.unsecureDAO = unsecureDAO;
        this.applicationDAO = applicationDAO;
        this.configurationDAO = configurationDAO;
        this.uploadedFileDAO = uploadedFileDAO;
        this.configurationFileDAO = configurationFileDAO;
        this.iconDAO = iconDAO;
        this.pushService = pushService;
        if (!this.baseDirectory.exists()) {
            this.baseDirectory.mkdirs();
        }
        this.apkFileAnalyzer = apkFileAnalyzer;

        this.baseUrl = baseUrl;
    }

    // =================================================================================================================
    @Operation(
            summary = "Get all files",
            description = "Gets the list of all available files"
    )
    @ApiResponse(
            responseCode = "200",
            content = @Content(
                    array = @ArraySchema(schema = @Schema(implementation = FileView.class))
            )
    )
    @GET
    @Path("/search")
    @Produces(MediaType.APPLICATION_JSON)
    public Response getAllFiles() {
        if (!SecurityContext.get().hasPermission("files")) {
            logger.error("Unauthorized attempt to access file list by user " +
                    SecurityContext.get().getCurrentUserName());
            return Response.PERMISSION_DENIED();
        }
        return Response.OK(this.generateFilesList((String)null));
    }

    // =================================================================================================================
    @Operation(
            summary = "Remove a file",
            description = "Removes the file from the MDM server"
    )
    @POST
    @Path("/remove")
    public Response removeFile(FileView file) {
        if (!SecurityContext.get().hasPermission("edit_files")) {
            logger.error("Unauthorized attempt to remove a file by user " +
                    SecurityContext.get().getCurrentUserName());
            return Response.PERMISSION_DENIED();
        }
        if (file == null || file.getId() == null) {
            return Response.ERROR("error.file.deletion");
        }

        return SecurityContext.get().getCurrentUser().map(u -> {
            Customer customer = customerDAO.findById(u.getCustomerId());
            UploadedFile dbFile = uploadedFileDAO.getById(file.getId());
            if (dbFile == null) {
                return Response.ERROR("error.file.deletion");
            }

            // Check if file is not used
            if (this.configurationFileDAO.isFileUsed(dbFile.getId())) {
                return Response.FILE_USED();
            } else if (this.iconDAO.isFileUsed(dbFile.getId())) {
                return Response.FILE_USED();
            }

            if (!dbFile.isExternal()) {
                String storedPath = dbFile.getFilePath();
                try {
                    File resolved = FileUtil.resolveCustomerFile(customer, filesDirectory, storedPath);
                    logger.info("File {} is removed by user {}", storedPath, SecurityContext.get().getCurrentUserName());
                    uploadedFileDAO.remove(dbFile.getId());
                    deleteUnreferencedFile(customer, resolved);
                    return Response.OK();
                } catch (IOException e) {
                    logger.error("Failed to remove file {}", storedPath, e);
                    return Response.ERROR("error.file.deletion");
                }
            } else {
                logger.info("External file {} ({}) is removed by user {}",
                        dbFile.getDescription(), dbFile.getExternalUrl(), SecurityContext.get().getCurrentUserName());
                uploadedFileDAO.remove(dbFile.getId());
                return Response.OK();
            }
        }).orElse(Response.PERMISSION_DENIED());
    }

    // =================================================================================================================
    @Operation(
            summary = "Complete file upload",
            description = "Commits the file upload to MDM server. Returns the uploaded file data"
    )
    @ApiResponse(
            responseCode = "200",
            content = @Content(schema = @Schema(implementation = FileView.class))
    )
    @POST
    @Path("/update")
    public Response updateFile(UploadedFile uploadedFile) {
        if (!SecurityContext.get().hasPermission("edit_files")) {
            logger.error("Unauthorized attempt to update a file by user " +
                    SecurityContext.get().getCurrentUserName());
            return Response.PERMISSION_DENIED();
        }
        // #30607: the path is stored for external files too, and is used when the file becomes non-external
        if (!FileUtil.isSafePath(uploadedFile.getFilePath())) {
            logger.error("Attempt to save a file with unsafe path: " + uploadedFile.getFilePath());
            return Response.PERMISSION_DENIED();
        }
        if (uploadedFile.getId() == null) {
            if (!uploadedFile.isExternal()) {
                return createFileInternal(uploadedFile);
            } else {
                return createExternalFileInternal(uploadedFile);
            }
        } else {
            return updateFileInternal(uploadedFile);
        }
    }

    private Response createFileInternal(UploadedFile uploadedFile) {
        if (uploadedFile.getFilePath() == null) {
            uploadedFile.setFilePath("");
        }
        String tmpdir = System.getProperty("java.io.tmpdir");
        // Only an uploaded temp file may be moved: startsWith(tmpdir) could be bypassed with ".."
        if (!FileUtil.isSafePath(uploadedFile.getFilePath()) ||
            !FileUtil.isUploadedTmpFile(uploadedFile.getTmpPath(), tmpdir)) {
            logger.error("Attempt to create a file with unsafe path: " + uploadedFile.getFilePath() +
                    " tmp path: " + uploadedFile.getTmpPath());
            return Response.PERMISSION_DENIED();
        }

        String fname = uploadedFile.getFileName();
        // Empty fname means using the default name from tmp path (processed by moveFile)
        if (fname.equals("")) {
            fname = FileUtil.getNameFromTmpPath(uploadedFile.getTmpPath());
            while (fname.startsWith("/")) {
                fname = fname.substring(1);
            }
            uploadedFile.setFilePath(fname);
        }
        final String fileName = fname;
        // #30610: the web panel update files can't be created by users
        if (FileUtil.isReservedFileName(uploadedFile.getFilePath())) {
            logger.error("Attempt to create a file with reserved name: " + uploadedFile.getFilePath());
            return Response.PERMISSION_DENIED();
        }

        return SecurityContext.get().getCurrentUser().map(u -> {
            Customer customer = customerDAO.findById(u.getCustomerId());
            try {
                File movedFile = FileUtil.moveFile(customer, filesDirectory, uploadedFile.getSubdir(), uploadedFile.getTmpPath(), fileName);
                if (movedFile != null) {
                    BasicFileAttributes attrs = Files.readAttributes(movedFile.toPath(), BasicFileAttributes.class);
                    uploadedFile.setUploadTime(attrs.creationTime().toMillis());
                    uploadedFile.setCustomerId(customer.getId());
                    uploadedFileDAO.insert(uploadedFile);
                    uploadedFile.setUrl(uploadedFile.getUrl(baseUrl, customer));

                    return Response.OK(uploadedFile);
                } else {
                    return Response.ERROR("error.file.save");
                }
            } catch (FileExistsException e) {
                logger.warn("File {} already exists", uploadedFile.getFilePath());
                return Response.FILE_EXISTS();
            } catch (IOException e) {
                logger.warn("While creating file {}: {}", uploadedFile.getFilePath(), e.getMessage());
                e.printStackTrace();
                return Response.INTERNAL_ERROR();
            }
        }).orElse(Response.PERMISSION_DENIED());
    }

    private Response createExternalFileInternal(UploadedFile uploadedFile) {
        if (uploadedFile.getExternalUrl() == null || uploadedFile.getExternalUrl().trim().equals("")) {
            logger.warn("While creating external file: empty URL");
            return Response.ERROR();
        }
        return SecurityContext.get().getCurrentUser().map(u -> {
            if (uploadedFile.getFilePath() == null) {
                // It was previously set as NOT NULL
                uploadedFile.setFilePath("");
            }
            Customer customer = customerDAO.findById(u.getCustomerId());
            uploadedFile.setCustomerId(customer.getId());
            uploadedFileDAO.insert(uploadedFile);
            uploadedFile.setUrl(uploadedFile.getUrl(baseUrl, customer));

            return Response.OK(uploadedFile);
        }).orElse(Response.PERMISSION_DENIED());
    }

    private void deleteUnreferencedFile(Customer customer, File resolved) throws IOException {
        if (resolved == null || !resolved.isFile()) return;
        String subdir = customer.getFilesDir();
        File root = StringUtil.isEmpty(subdir) ? baseDirectory : new File(baseDirectory, subdir);
        for (UploadedFile other : uploadedFileDAO.getAll()) {
            if (!other.isExternal() && other.getFilePath() != null && resolved.equals(
                    FileUtil.resolveDownloadFile(root.getPath(), other.getFilePath()
                            .replace('\\', '/').replaceFirst("^/+", "")))) {
                return;
            }
        }
        Files.delete(resolved.toPath());
    }

    private Response replaceFileContent(Customer customer, UploadedFile stored, UploadedFile replacement) {
        String upload = replacement.getTmpPath();
        if (!FileUtil.isUploadedTmpFile(upload, System.getProperty("java.io.tmpdir"))) {
            return Response.PERMISSION_DENIED();
        }
        if (StringUtil.isEmpty(replacement.getFilePath())) {
            replacement.setFilePath(FileUtil.getNameFromTmpPath(upload));
        }
        File original = stored.isExternal() ? null
                : FileUtil.resolveCustomerFile(customer, filesDirectory, stored.getFilePath());
        File destination = FileUtil.resolveCustomerFile(customer, filesDirectory, replacement.getFilePath());
        if (destination == null || !FileUtil.isSafePath(replacement.getFilePath())) {
            return Response.PERMISSION_DENIED();
        }
        boolean samePath = destination.equals(original);
        if (!samePath && destination.exists()) return Response.FILE_EXISTS();

        var target = destination.toPath();
        try {
            Files.createDirectories(target.getParent());
            var staged = Files.createTempFile(target.getParent(), ".upload-", ".tmp");
            try {
                Files.copy(new File(upload).toPath(), staged, StandardCopyOption.REPLACE_EXISTING);
                replacement.setUploadTime(Files.getLastModifiedTime(staged).toMillis());
                if (samePath && destination.isFile()) {
                    // Keep a rollback copy until the metadata update succeeds.
                    var backup = Files.createTempFile(target.getParent(), ".previous-", ".tmp");
                    try {
                        Files.copy(target, backup, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES);
                        Files.move(staged, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                    } catch (IOException e) {
                        Files.deleteIfExists(backup);
                        throw e;
                    }
                    try {
                        uploadedFileDAO.update(replacement);
                    } catch (RuntimeException e) {
                        Files.move(backup, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                        throw e;
                    }
                    cleanupReplacementFile(backup, stored.getId());
                } else {
                    Files.move(staged, target);
                    try {
                        uploadedFileDAO.update(replacement);
                    } catch (RuntimeException e) {
                        Files.deleteIfExists(target);
                        throw e;
                    }
                    if (!samePath) {
                        try {
                            deleteUnreferencedFile(customer, original);
                        } catch (IOException | PersistenceException e) {
                            logger.warn("File {} updated; could not remove previous content ({})",
                                    stored.getId(), e.getClass().getSimpleName());
                        }
                    }
                }
            } finally {
                cleanupReplacementFile(staged, stored.getId());
            }
            cleanupReplacementFile(new File(upload).toPath(), stored.getId());
            return Response.OK();
        } catch (java.nio.file.FileAlreadyExistsException e) {
            return Response.FILE_EXISTS();
        } catch (IOException e) {
            logger.error("Could not replace uploaded file {}", stored.getId(), e);
            return Response.ERROR("error.file.save");
        }
    }

    private static void cleanupReplacementFile(java.nio.file.Path path, int fileId) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException e) {
            logger.warn("Could not remove temporary replacement file for file {}", fileId, e);
        }
    }

    private Response updateFileInternal(UploadedFile uploadedFile) {
        return SecurityContext.get().getCurrentUser().map(u -> {
            Customer customer = customerDAO.findById(u.getCustomerId());
            // getById refuses another customer's file; the client doesn't send customerId,
            // so the stored one is used for the ownership check in updateRecord
            UploadedFile dbFile = uploadedFileDAO.getById(uploadedFile.getId());
            if (dbFile == null) {
                return Response.ERROR("error.file.save");
            }
            uploadedFile.setCustomerId(dbFile.getCustomerId());
            if (!uploadedFile.isExternal()) {
                if (uploadedFile.getFilePath() == null) {
                    uploadedFile.setFilePath("");
                }
                String oldFilePath = dbFile.getFilePath() != null ? dbFile.getFilePath() : "";
                // #30607: an unsafe path could be stored before it was checked for external files
                if (!FileUtil.isSafePath(dbFile.getFilePath())) {
                    logger.error("Attempt to update a file with unsafe stored path: " + dbFile.getFilePath());
                    return Response.PERMISSION_DENIED();
                }
                // #30610: neither replace the content of the web panel update files nor rename a file to them;
                // checked before the old file is deleted
                boolean replaced = !StringUtil.isEmpty(uploadedFile.getTmpPath());
                boolean renamed = !oldFilePath.isEmpty() && !oldFilePath.equals(uploadedFile.getFilePath());
                if (replaced && FileUtil.isReservedFileName(dbFile.getFilePath()) ||
                        renamed && FileUtil.isReservedFileName(uploadedFile.getFilePath())) {
                    logger.error("Attempt to update a file with reserved name: {} -> {}",
                            dbFile.getFilePath(), uploadedFile.getFilePath());
                    return Response.PERMISSION_DENIED();
                }
                if (replaced) {
                    return replaceFileContent(customer, dbFile, uploadedFile);
                }
                if (renamed) {
                    if (!FileUtil.isSafePath(uploadedFile.getFilePath())) {
                        logger.error("Attempt to move a file to unsafe path: " + uploadedFile.getFilePath());
                        return Response.PERMISSION_DENIED();
                    }
                    String srcPath = String.format("%s/%s/%s", filesDirectory, customer.getFilesDir(), oldFilePath);
                    File movedFile = FileUtil.moveFile(customer, filesDirectory, "",
                            srcPath, uploadedFile.getFilePath());
                    if (movedFile == null) {
                        logger.error("Failed to move a file to path: " + uploadedFile.getFilePath());
                        return Response.ERROR("error.file.save");
                    }
                } else if (oldFilePath.isEmpty()) {
                    return Response.ERROR("error.file.save");
                }
            }
            uploadedFileDAO.update(uploadedFile);
            return Response.OK();
        }).orElse(Response.PERMISSION_DENIED());
    }

    // =================================================================================================================
    @Operation(
            summary = "Search files",
            description = "Search files meeting the specified filter value"
    )
    @ApiResponse(
            responseCode = "200",
            content = @Content(
                    array = @ArraySchema(schema = @Schema(implementation = FileView.class))
            )
    )
    @GET
    @Path("/search/{value}")
    @Produces(MediaType.APPLICATION_JSON)
    public Response getFilesByName(@PathParam("value") @Parameter(description = "A filter value") String value) {
        if (!SecurityContext.get().hasPermission("files")) {
            logger.error("Unauthorized attempt to access file list by user " +
                    SecurityContext.get().getCurrentUserName());
            return Response.PERMISSION_DENIED();
        }
        return Response.OK(this.generateFilesList(value));
    }

    // =================================================================================================================
    @Operation(
            summary = "Get applications",
            description = "Gets the list of applications using the file"
    )
    @ApiResponse(
            responseCode = "200",
            content = @Content(
                    array = @ArraySchema(schema = @Schema(implementation = Application.class))
            )
    )
    @GET
    @Path("/apps/{url}")
    @Produces(MediaType.APPLICATION_JSON)
    public Response getApplicationsForFile(@PathParam("url")
                                           @Parameter(description = "An URL referencing the file") String url) {
        if (!SecurityContext.get().hasPermission("files")) {
            logger.error("Unauthorized attempt to access file list by user " +
                    SecurityContext.get().getCurrentUserName());
            return Response.PERMISSION_DENIED();
        }
        try {
            String decodedUrl = URLDecoder.decode(url, "UTF-8");
            return Response.OK(this.applicationDAO.getAllApplicationsByUrl(decodedUrl));
        } catch (Exception e) {
            logger.error("Unexpected error when getting the list of applications by URL", e);
            return Response.INTERNAL_ERROR();
        }
    }

    // =================================================================================================================
    @Operation(
            summary = "Get storage limit",
            description = "Gets the storage limit of a customer in the multi-tenant environment"
    )
    @ApiResponse(
            responseCode = "200",
            content = @Content(schema = @Schema(implementation = LimitResponse.class))
    )
    @GET
    @Path("/limit")
    @Produces(MediaType.APPLICATION_JSON)
    public Response getStorageLimit() {
        LimitResponse lr = new LimitResponse();
        if (!unsecureDAO.isSingleCustomer()) {
            // Check the disk size in multi-tenant mode
            Customer currentCustomer = customerDAO.findById(SecurityContext.get().getCurrentCustomerId().get());
            if (!currentCustomer.isMaster() && currentCustomer.getSizeLimit() > 0) {
                File userDir = new File(this.filesDirectory, currentCustomer.getFilesDir());
                long userDirSize = 0;
                if (userDir.exists()) {
                    userDirSize = FileUtils.sizeOfDirectory(userDir);
                }
                lr.setSizeUsed((int) (userDirSize / 1048576l));
                lr.setSizeLimit(currentCustomer.getSizeLimit());
            }
        }
        return Response.OK(lr);
    }

    // =================================================================================================================
    @Operation(
            summary = "Get file configurations",
            description = "Gets the list of configurations using requested file"
    )
    @ApiResponse(
            responseCode = "200",
            content = @Content(
                    array = @ArraySchema(schema = @Schema(implementation = ApplicationConfigurationLink.class))
            )
    )
    @GET
    @Path("/configurations/{id}")
    @Produces(MediaType.APPLICATION_JSON)
    public Response getFileConfigurations(@PathParam("id")
                                          @Parameter(description = "File ID", schema = @Schema(type = "integer"))
                                              Integer id) {
        if (!SecurityContext.get().hasPermission("files")) {
            logger.error("Unauthorized attempt to get file configurations by user " +
                    SecurityContext.get().getCurrentUserName());
            return Response.PERMISSION_DENIED();
        }
        return Response.OK(this.uploadedFileDAO.getFileConfigurations(id));
    }

    // =================================================================================================================
    @Operation(
            summary = "Update file configurations",
            description = "Updates the list of configurations using requested file"
    )
    @POST
    @Path("/configurations")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response updateFileConfigurations(LinkConfigurationsToFileRequest request) {
        if (!SecurityContext.get().hasPermission("edit_files")) {
            logger.error("Unauthorized attempt to update file configurations by user " +
                    SecurityContext.get().getCurrentUserName());
            return Response.PERMISSION_DENIED();
        }
        try {
            User user = SecurityContext.get().getCurrentUser().get();
            if (request != null && request.getConfigurations() != null && !user.isAllConfigAvailable()) {
                // Keep only configurations accessible to the current user (DAO enforces tenant/config ownership in SQL)
                request.getConfigurations().removeIf(c -> c == null ||
                        user.getConfigurations() == null ||
                        user.getConfigurations()
                                .stream()
                                .noneMatch(uc -> uc.getId() == c.getConfigurationId()));
            }
            logger.info("File configurations updated by user " + SecurityContext.get().getCurrentUserName());
            this.uploadedFileDAO.updateFileConfigurations(request != null ? request.getConfigurations() : null);

            if (request != null && request.getConfigurations() != null) {
                for (FileConfigurationLink configurationLink : request.getConfigurations()) {
                    if (configurationLink != null && configurationLink.isNotify()) {
                        this.pushService.notifyDevicesOnUpdate(configurationLink.getConfigurationId());
                    }
                }
            }

            return Response.OK();
        } catch (com.hmdm.security.SecurityException e) {
            logger.warn("Unauthorized attempt to update file configurations: {}", e.getMessage());
            return Response.PERMISSION_DENIED();
        } catch (Exception e) {
            logger.error("Unexpected error when updating file configurations", e);
            return Response.INTERNAL_ERROR();
        }
    }

    // =================================================================================================================
    @Operation(
            summary = "Upload raw file",
            description = "Uploads the raw file to server (without attempt to parse APK). Returns a path to uploaded file"
    )
    @ApiResponse(
            responseCode = "200",
            content = @Content(schema = @Schema(implementation = FileUploadResult.class))
    )
    @POST
    @Produces(MediaType.APPLICATION_JSON)
    @Consumes(MediaType.MULTIPART_FORM_DATA)
    @Path("/raw")
    public Response uploadFilesRaw(@FormDataParam("file") InputStream uploadedInputStream,
                                   @Parameter(description = "A file to upload",
                                              schema = @Schema(type = "string", format = "binary"))
                                   @FormDataParam("file") FormDataContentDisposition fileDetail) throws Exception {
        return uploadFilesInternal(uploadedInputStream, fileDetail, false);
    }

    // =================================================================================================================
    @Operation(
            summary = "Upload file or application",
            description = "Uploads the file or application to server. Returns a path to uploaded file"
    )
    @ApiResponse(
            responseCode = "200",
            content = @Content(schema = @Schema(implementation = FileUploadResult.class))
    )
    @POST
    @Produces(MediaType.APPLICATION_JSON)
    @Consumes(MediaType.MULTIPART_FORM_DATA)
    public Response uploadFiles(@FormDataParam("file") InputStream uploadedInputStream,
                                @Parameter(description = "A file to upload",
                                        schema = @Schema(type = "string", format = "binary"))
                                @FormDataParam("file") FormDataContentDisposition fileDetail) throws Exception {
        return uploadFilesInternal(uploadedInputStream, fileDetail, true);
    }

    // =================================================================================================================
    private Response uploadFilesInternal(InputStream uploadedInputStream,
                                         FormDataContentDisposition fileDetail,
                                         boolean parseFile) throws Exception {
        if (!SecurityContext.get().hasPermission("edit_files")) {
            logger.error("Unauthorized attempt to upload a file by user " +
                    SecurityContext.get().getCurrentUserName());
            return Response.PERMISSION_DENIED();
        }
        File uploadFile = null;
        try {
            // For some reason, the browser sends the file name in ISO_8859_1, so we use a workaround to convert
            // it to UTF_8 and enable non-ASCII characters
            // https://stackoverflow.com/questions/50582435/jersey-filename-encoded
            String fileName = new String(fileDetail.getFileName().getBytes(StandardCharsets.ISO_8859_1), StandardCharsets.UTF_8);
            String adjustedFileName = FileUtil.adjustFileName(fileName);
            uploadFile = FileUtil.createTempFile(adjustedFileName);
            FileUtil.writeToFile(uploadedInputStream, uploadFile.getAbsolutePath());

            FileUploadResult result = new FileUploadResult();
            result.setName(fileName);

            if (!unsecureDAO.isSingleCustomer()) {
                // Check the disk size in multi-tenant mode
                Customer currentCustomer = customerDAO.findById(SecurityContext.get().getCurrentCustomerId().get());
                if (!currentCustomer.isMaster() && currentCustomer.getSizeLimit() > 0) {
                    File userDir = new File(this.filesDirectory, currentCustomer.getFilesDir());
                    long userDirSize = 0;
                    long uploadFileSize = uploadFile.length();
                    if (userDir.exists()) {
                        userDirSize = FileUtils.sizeOfDirectory(userDir);
                    }
                    long totalSizeMb = (userDirSize + uploadFileSize) / 1048576l;
                    if (totalSizeMb > currentCustomer.getSizeLimit()) {
                        uploadFile.delete();
                        logger.warn("Storage limit exceeded for customer {}: {}/{}", currentCustomer.getName(),
                                totalSizeMb, currentCustomer.getSizeLimit());
                        return Response.ERROR("error.size.limit.exceeded",
                                "" + totalSizeMb + " / " + currentCustomer.getSizeLimit());
                    }
                }
            }

            result.setServerPath(uploadFile.getAbsolutePath());

            if (parseFile && fileName.endsWith("apk")) {
                final APKFileDetails apkFileDetails;
                apkFileDetails = this.apkFileAnalyzer.analyzeFile(uploadFile.getAbsolutePath());
                result.setFileDetails(apkFileDetails);

                ApplicationVersion version;
                if (apkFileDetails.getVersionCode() != 0) {
                    version = this.applicationDAO.findApplicationVersionByCode(apkFileDetails.getPkg(), apkFileDetails.getVersionCode());
                    if (version != null && !version.getVersion().equals(apkFileDetails.getVersion())) {
                        logger.warn("Version of {} with code {} already exists, name {}", apkFileDetails.getPkg(),
                                apkFileDetails.getVersionCode(), version.getVersion());
                        // Version with the same version code but different version name exists
                        // This is a violation of Android versioning guidelines - disable upload
                        uploadFile.delete();
                        return Response.DUPLICATE_ENTITY("form.application.version.code.exists");
                    }
                }

                version = this.applicationDAO.findApplicationVersion(apkFileDetails.getPkg(), apkFileDetails.getVersion());
                if (StringUtil.isEmpty(apkFileDetails.getArch())){
                    if (version != null) {
                        result.setExists(true);
                    }
                } else if (apkFileDetails.getArch().equals(Application.ARCH_ARMEABI)) {
                    // If version for arm64 is already uploaded, set the complete flag
                    result.setComplete(version != null && !StringUtil.isEmpty(version.getUrlArm64()));
                    // Check if version is already uploaded
                    result.setExists(version != null && (!version.isSplit() || !StringUtil.isEmpty(version.getUrlArmeabi())));
                } else if (apkFileDetails.getArch().equals(Application.ARCH_ARM64)) {
                    result.setComplete(version != null && !StringUtil.isEmpty(version.getUrlArmeabi()));
                    result.setExists(version != null && (!version.isSplit() || !StringUtil.isEmpty(version.getUrlArm64())));
                }

                // #29561: saving the version replaces a file with the same name, which breaks another version
                // using it (e.g. a rollback). Replacing is allowed only for the file of the same package and version
                // (re-upload of a broken file)
                Customer customer = customerDAO.findById(SecurityContext.get().getCurrentCustomerId().get());
                String customerDir = customer.getFilesDir() != null ? customer.getFilesDir() : "";
                File existingFile = new File(new File(this.filesDirectory, customerDir), adjustedFileName);
                if (existingFile.exists() && !isVersionFile(version, adjustedFileName)) {
                    uploadFile.delete();
                    logger.warn("APK file {} already exists and does not belong to {} version {}",
                            adjustedFileName, apkFileDetails.getPkg(), apkFileDetails.getVersion());
                    return Response.ERROR("error.file.name.used");
                }

                final List<Application> dbAppsByPkg = this.applicationDAO.findByPackageId(apkFileDetails.getPkg());
                if (!dbAppsByPkg.isEmpty()) {
                    final Application dbApp = dbAppsByPkg.get(0);
                    final Application dbAppCopy = new Application();
                    dbAppCopy.setId(dbApp.getId());
                    dbAppCopy.setShowIcon(dbApp.getShowIcon());
                    dbAppCopy.setUseKiosk(dbApp.getUseKiosk());
                    dbAppCopy.setRunAfterInstall(dbApp.isRunAfterInstall());
                    dbAppCopy.setRunAtBoot(dbApp.isRunAtBoot());
                    dbAppCopy.setSystem(dbApp.isSystem());
                    dbAppCopy.setName(dbApp.getName());
                    dbAppCopy.setPkg(dbApp.getPkg());
                    dbAppCopy.setCategoryId(dbApp.getCategoryId());

                    result.setApplication(dbAppCopy);
                }
            }


            return Response.OK(result);
        } catch (Exception e) {
            if (uploadFile != null && uploadFile.exists()) {
                uploadFile.delete();
            }
            logger.error("Unexpected error when handling file upload", e);
            return Response.ERROR();
        }
    }

    // Checks whether the file (by name) is referenced by any URL of the application version (#29561)
    private static boolean isVersionFile(ApplicationVersion version, String fileName) {
        if (version == null) {
            return false;
        }
        String suffix = "/" + fileName;
        return Stream.of(version.getUrl(), version.getUrlArmeabi(), version.getUrlArm64())
                .anyMatch(url -> url != null && url.endsWith(suffix));
    }

    // =================================================================================================================
    @Operation(
            summary = "Download a file",
            description = "Downloads the content of the file"
    )
    @ApiResponse(
            responseCode = "200",
            headers = {
                    @Header(name = "Content-Disposition")
            }
    )
    @GET
    @Path("/{filePath: .+}")
    @Produces(MediaType.APPLICATION_OCTET_STREAM)
    public jakarta.ws.rs.core.Response downloadFile(@PathParam("filePath")
                                                    @Parameter(description = "A path to a file")
                                                        String filePath) throws Exception {
        SecurityContext context = SecurityContext.get();
        if (context == null || !context.hasPermission("files")) {
            return jakarta.ws.rs.core.Response.status(403)
                    .header("X-HMDM-Permission-Denied", "1")
                    .build();
        }
        Integer customerId = context.getCurrentCustomerId().orElse(null);
        if (customerId == null || filePath == null || filePath.isEmpty() || filePath.indexOf(0) >= 0) {
            return jakarta.ws.rs.core.Response.status(404).build();
        }
        UploadedFile upload = uploadedFileDAO.getByPath(customerId, filePath);
        if (upload == null || upload.isExternal()) {
            return jakarta.ws.rs.core.Response.status(404).build();
        }

        Customer customer = customerDAO.findById(customerId);
        if (customer == null) {
            return jakarta.ws.rs.core.Response.status(404).build();
        }
        String subdir = customer.getFilesDir();
        File root = subdir == null || subdir.isEmpty() ? baseDirectory : new File(baseDirectory, subdir);
        String relativeFilePath = filePath.replaceFirst("^/+", "");
        File file = relativeFilePath.isEmpty() ? null : FileUtil.resolveDownloadFile(root.getPath(), relativeFilePath);
        if (file == null) {
            return jakarta.ws.rs.core.Response.status(404).build();
        } else {
            ContentDisposition contentDisposition = ContentDisposition.type("attachment")
                    .fileName(file.getName())
                    .creationDate(new Date())
                    .build();
            return jakarta.ws.rs.core.Response.ok((StreamingOutput) output -> {
                Files.copy(file.toPath(), output);
            }).header("Content-Disposition", contentDisposition).build();
        }
    }

    private List<FileView> generateFilesList(String value) {
        List<FileView> files = SecurityContext.get().getCurrentUser().map(u -> {
            Customer customer = customerDAO.findById(u.getCustomerId());

            List<UploadedFile> customerFiles = value != null ?
                    uploadedFileDAO.getAllByValue(value) :
                    uploadedFileDAO.getAll();
            List<FileView> result = customerFiles.stream()
                    .map(f -> {
                        FileView hFile = new FileView(f, this.baseUrl, this.filesDirectory, customer);
                        hFile.setUsedByConfigurations(this.configurationFileDAO.getUsingConfigurations(customer.getId(), hFile.getId()));
                        hFile.setUsedByIcons(this.iconDAO.getUsingIcons(customer.getId(), hFile.getId()));
                        return hFile;
                    })
                    .collect(Collectors.toList());
            return result;

        }).orElse(new LinkedList<>());

        return files;
    }
}
