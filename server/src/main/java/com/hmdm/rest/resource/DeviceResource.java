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
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.nio.charset.StandardCharsets;
import java.text.DateFormat;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.StreamingOutput;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hmdm.notification.PushService;
import com.hmdm.notification.persistence.domain.PushMessage;
import com.hmdm.persistence.*;
import com.hmdm.persistence.domain.*;
import com.hmdm.rest.json.*;
import com.hmdm.rest.json.view.devicelist.DeviceListView;
import com.hmdm.rest.json.view.devicelist.DeviceView;
import com.hmdm.security.SecurityContext;
import com.hmdm.security.SecurityException;
import com.hmdm.service.DeviceApplicationsStatus;
import com.hmdm.service.DeviceConfigFilesStatus;
import com.hmdm.service.DeviceStatusService;
import com.hmdm.util.CsvUtil;
import java.util.ArrayList;
import java.util.function.Function;
import org.glassfish.jersey.media.multipart.ContentDisposition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Tag(name = "Device")
@SecurityRequirement(name = "Bearer Token")
@Singleton
@Path("/private/devices")
public class DeviceResource {

    private static final Logger log = LoggerFactory.getLogger(DeviceResource.class);
    private static final ObjectMapper EXPORT_OBJECT_MAPPER = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    private DeviceDAO deviceDAO;
    private ConfigurationDAO configurationDAO;
    private PushService pushService;
    private ConfigurationFileDAO configurationFileDAO;
    private CommonDAO commonDAO;
    private UnsecureDAO unsecureDAO;
    private UserRoleSettingsDAO userRoleSettingsDAO;

    /**
     * <p>A constructor required by Swagger.</p>
     */
    public DeviceResource() {
    }

    public DeviceResource(DeviceDAO deviceDAO,
                          ConfigurationDAO configurationDAO,
                          PushService pushService,
                          ConfigurationFileDAO configurationFileDAO,
                          CommonDAO commonDAO,
                          UnsecureDAO unsecureDAO) {
        this(deviceDAO, configurationDAO, pushService, configurationFileDAO, commonDAO, unsecureDAO, null);
    }

    @Inject
    public DeviceResource(DeviceDAO deviceDAO,
                          ConfigurationDAO configurationDAO,
                          PushService pushService,
                          ConfigurationFileDAO configurationFileDAO,
                          CommonDAO commonDAO,
                          UnsecureDAO unsecureDAO,
                          UserRoleSettingsDAO userRoleSettingsDAO) {
        this.deviceDAO = deviceDAO;
        this.configurationDAO = configurationDAO;
        this.pushService = pushService;
        this.configurationFileDAO = configurationFileDAO;
        this.commonDAO = commonDAO;
        this.unsecureDAO = unsecureDAO;
        this.userRoleSettingsDAO = userRoleSettingsDAO;
    }

    // =================================================================================================================
    @Operation(
            summary = "Search devices",
            description = "Search devices meeting the specified filter value"
    )
    @ApiResponse(
            responseCode = "200",
            content = @Content(schema = @Schema(implementation = DeviceListView.class))
    )
    @POST
    @Path("/search")
    @Produces(MediaType.APPLICATION_JSON)
    public Response getAllDevices(DeviceSearchRequest request) {
        if (request == null || !PaginatedData.isValidPage(request.getPageNum(), request.getPageSize())) {
            return Response.ERROR("Invalid device search pagination");
        }
        PaginatedData<Device> devices = this.deviceDAO.getAllDevices(request);
        Integer[] ids = devices.getItems().stream().map(Device::getConfigurationId)
                .filter(Objects::nonNull).distinct().toArray(Integer[]::new);
        var configurations = configurationDAO.getDevicePageConfigurations(ids);
        var files = configurationFileDAO.getDevicePageFiles(ids);
        for (Configuration configuration : configurations.values()) {
            configuration.setFiles(files.getOrDefault(configuration.getId(), List.of()));
            if (configuration.getMainAppId() != null && configuration.getMainAppId() > 0 &&
                    configuration.getEventReceivingComponent() != null && !configuration.getEventReceivingComponent().isEmpty()) {
                configuration.setBaseUrl(configurationDAO.getBaseUrl());
            }
        }
        for (Device device : devices.getItems()) {
            Configuration configuration = device.getConfigurationId() == null ? null : configurations.get(device.getConfigurationId());
            if (configuration == null) {
                log.error("Missing configuration {} for device ID {}", device.getConfigurationId(), device.getId());
                device.setConfigurationId(null);
            } else {
                device.setConfiguration(configuration);
            }
        }

        final List<DeviceView> deviceViews = devices.getItems().stream()
                .filter(d -> d.getConfigurationId() != null)
                .map(DeviceView::new)
                .collect(Collectors.toList());
        PaginatedData<DeviceView> devicesPage = new PaginatedData<>(deviceViews, devices.getTotalItemsCount());

        DeviceListView view = new DeviceListView(configurations.values(), devicesPage);

        return Response.OK(view);

    }

    // =================================================================================================================
    private record ExportRowContext(Device device, Configuration configuration, DeviceInfo info, DateFormat dateFormat) {
    }

    private record ExportColumn(String header, boolean needsInfo, Function<ExportRowContext, String> valueExtractor) {
    }

    @Operation(
            summary = "Export devices as CSV",
            description = "Streams devices matching the search filter as UTF-8 CSV using the current role's visible UI columns"
    )
    @POST
    @Path("/export")
    @Produces("text/csv; charset=UTF-8")
    public jakarta.ws.rs.core.Response exportDevices(DeviceSearchRequest request) {
        User currentUser = SecurityContext.get().getCurrentUser().orElse(null);
        if (currentUser == null) {
            return jakarta.ws.rs.core.Response.status(403)
                    .header("X-HMDM-Permission-Denied", "1")
                    .build();
        }

        UserRoleSettings roleSettings = null;
        if (this.userRoleSettingsDAO != null && currentUser.getUserRole() != null) {
            roleSettings = this.userRoleSettingsDAO.getUserRoleSettings(currentUser.getUserRole().getId());
        }
        if (roleSettings == null) {
            roleSettings = new UserRoleSettings();
        }
        Settings customerSettings = this.commonDAO != null ? this.commonDAO.getSettings() : null;
        List<ExportColumn> columns = buildExportColumns(roleSettings, customerSettings);
        boolean parseInfo = columns.stream().anyMatch(ExportColumn::needsInfo);
        boolean needsFiles = Boolean.TRUE.equals(roleSettings.getColumnDisplayedDeviceFilesStatus());
        boolean needsApps = Boolean.TRUE.equals(roleSettings.getColumnDisplayedDeviceAppInstallStatus());
        boolean needsConfig = needsFiles || needsApps
                || Boolean.TRUE.equals(roleSettings.getColumnDisplayedDeviceConfiguration())
                || Boolean.TRUE.equals(roleSettings.getColumnDisplayedDevicePermissionsStatus());

        DeviceSearchRequest exportRequest = request != null ? request : new DeviceSearchRequest();
        ContentDisposition contentDisposition = ContentDisposition.type("attachment")
                .fileName("devices.csv")
                .creationDate(new Date())
                .build();

        return jakarta.ws.rs.core.Response.ok((StreamingOutput) output -> {
                    DateFormat dateFormat = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");
                    String headerLine = columns.stream()
                            .map(col -> CsvUtil.escapeCell(col.header()))
                            .collect(Collectors.joining(",")) + "\n";
                    output.write(headerLine.getBytes(StandardCharsets.UTF_8));

                    this.deviceDAO.exportDevices(exportRequest, items -> {
                        Map<Integer, Configuration> configurations = Map.of();
                        if (needsConfig) {
                            Integer[] ids = items.stream()
                                    .map(Device::getConfigurationId)
                                    .filter(Objects::nonNull)
                                    .distinct()
                                    .toArray(Integer[]::new);
                            configurations = configurationDAO.getDevicePageConfigurations(ids);
                            if (needsApps) {
                                for (Configuration config : configurations.values()) {
                                    if (config.getApplications() != null) {
                                        config.setApplications(config.getApplications().stream().filter(Application::isSelected).toList());
                                    }
                                }
                            }
                            if (needsFiles && configurationFileDAO != null && !configurations.isEmpty()) {
                                var files = configurationFileDAO.getDevicePageFiles(ids);
                                configurations.values().forEach(c -> c.setFiles(files.getOrDefault(c.getId(), List.of())));
                            }
                        }
                        for (Device device : items) {
                            Configuration cfg = device.getConfigurationId() == null
                                    ? null
                                    : configurations.get(device.getConfigurationId());
                            DeviceInfo info = parseInfo ? parseDeviceInfo(device.getInfo()) : null;
                            ExportRowContext ctx = new ExportRowContext(device, cfg, info, dateFormat);
                            String row = columns.stream()
                                    .map(col -> CsvUtil.escapeCell(col.valueExtractor().apply(ctx)))
                                    .collect(Collectors.joining(",")) + "\n";
                            output.write(row.getBytes(StandardCharsets.UTF_8));
                        }
                    });
                    output.flush();
                })
                .header("Cache-Control", "no-cache")
                .header("Content-Type", "text/csv; charset=UTF-8")
                .header("Content-Disposition", contentDisposition)
                .build();
    }

    private static List<ExportColumn> buildExportColumns(UserRoleSettings roleSettings, Settings customerSettings) {
        List<ExportColumn> columns = new ArrayList<>();
        if (Boolean.TRUE.equals(roleSettings.getColumnDisplayedDeviceStatus())) {
            columns.add(new ExportColumn("Status", false, ctx -> nullToEmpty(ctx.device().getStatusCode())));
        }
        if (Boolean.TRUE.equals(roleSettings.getColumnDisplayedDeviceDate())) {
            columns.add(new ExportColumn("Date", false, ctx -> formatTimestamp(ctx.device().getLastUpdate(), ctx.dateFormat())));
        }
        if (Boolean.TRUE.equals(roleSettings.getColumnDisplayedDeviceNumber())) {
            columns.add(new ExportColumn("Device number", false, ctx -> nullToEmpty(ctx.device().getNumber())));
        }
        if (Boolean.TRUE.equals(roleSettings.getColumnDisplayedDeviceImei())) {
            columns.add(new ExportColumn("IMEI", true, ctx -> resolveDeviceField(ctx.device().getImei(), ctx.info() != null ? ctx.info().getImei() : null)));
        }
        if (Boolean.TRUE.equals(roleSettings.getColumnDisplayedDevicePhone())) {
            columns.add(new ExportColumn("Phone number", true, ctx -> resolveDeviceField(ctx.device().getPhone(), ctx.info() != null ? ctx.info().getPhone() : null)));
        }
        if (Boolean.TRUE.equals(roleSettings.getColumnDisplayedDeviceModel())) {
            columns.add(new ExportColumn("Model", true, ctx -> ctx.info() != null ? nullToEmpty(ctx.info().getModel()) : ""));
        }
        if (Boolean.TRUE.equals(roleSettings.getColumnDisplayedDevicePermissionsStatus())) {
            columns.add(new ExportColumn("Permissions", true, ctx -> formatPermissionsStatus(ctx.info(), ctx.configuration())));
        }
        if (Boolean.TRUE.equals(roleSettings.getColumnDisplayedDeviceAppInstallStatus())) {
            columns.add(new ExportColumn("Installation", true, ctx -> formatInstallationStatus(ctx.configuration(), ctx.info(), ctx.device())));
        }
        if (Boolean.TRUE.equals(roleSettings.getColumnDisplayedDeviceFilesStatus())) {
            columns.add(new ExportColumn("Files", true, ctx -> formatFilesStatus(ctx.configuration(), ctx.info())));
        }
        if (Boolean.TRUE.equals(roleSettings.getColumnDisplayedDeviceConfiguration())) {
            columns.add(new ExportColumn("Configuration", false, ctx -> ctx.configuration() != null ? nullToEmpty(ctx.configuration().getName()) : ""));
        }
        if (Boolean.TRUE.equals(roleSettings.getColumnDisplayedDeviceDesc())) {
            columns.add(new ExportColumn("Description", false, ctx -> nullToEmpty(ctx.device().getDescription())));
        }
        if (Boolean.TRUE.equals(roleSettings.getColumnDisplayedDeviceGroup())) {
            columns.add(new ExportColumn("Group", false, ctx -> ctx.device().getGroups() == null
                    ? ""
                    : ctx.device().getGroups().stream()
                            .map(LookupItem::getName)
                            .filter(Objects::nonNull)
                            .collect(Collectors.joining("; "))));
        }
        if (Boolean.TRUE.equals(roleSettings.getColumnDisplayedLauncherVersion())) {
            columns.add(new ExportColumn("Launcher version", true, ctx -> resolveInstalledLauncherVersion(ctx.device(), ctx.info())));
        }
        if (Boolean.TRUE.equals(roleSettings.getColumnDisplayedBatteryLevel())) {
            columns.add(new ExportColumn("Battery level", true, ctx -> ctx.info() != null && ctx.info().getBatteryLevel() != null
                    ? ctx.info().getBatteryLevel() + "%"
                    : ""));
        }
        if (Boolean.TRUE.equals(roleSettings.getColumnDisplayedMdmMode())) {
            columns.add(new ExportColumn("MDM mode", true, ctx -> {
                Boolean mdm = ctx.info() != null && ctx.info().getMdmMode() != null
                        ? ctx.info().getMdmMode()
                        : ctx.device().getMdmMode();
                return formatBoolean(mdm);
            }));
        }
        if (Boolean.TRUE.equals(roleSettings.getColumnDisplayedDefaultLauncher())) {
            columns.add(new ExportColumn("Default launcher", true, ctx -> formatBoolean(ctx.info() != null ? ctx.info().getDefaultLauncher() : null)));
        }
        if (Boolean.TRUE.equals(roleSettings.getColumnDisplayedKioskMode())) {
            columns.add(new ExportColumn("Kiosk mode", true, ctx -> {
                Boolean kiosk = ctx.info() != null && ctx.info().getKioskMode() != null
                        ? ctx.info().getKioskMode()
                        : ctx.device().getKioskMode();
                return formatBoolean(kiosk);
            }));
        }
        if (Boolean.TRUE.equals(roleSettings.getColumnDisplayedAndroidVersion())) {
            columns.add(new ExportColumn("Android version", true, ctx -> resolveDeviceField(
                    ctx.device().getAndroidVersion(),
                    ctx.info() != null ? ctx.info().getAndroidVersion() : null)));
        }
        if (Boolean.TRUE.equals(roleSettings.getColumnDisplayedEnrollmentDate())) {
            columns.add(new ExportColumn("Enrollment date", false, ctx -> formatTimestamp(ctx.device().getEnrollTime(), ctx.dateFormat())));
        }
        if (Boolean.TRUE.equals(roleSettings.getColumnDisplayedSerial())) {
            columns.add(new ExportColumn("Serial", true, ctx -> resolveDeviceField(
                    ctx.device().getSerial(),
                    ctx.info() != null ? ctx.info().getSerial() : null)));
        }
        if (Boolean.TRUE.equals(roleSettings.getColumnDisplayedPublicIp())) {
            columns.add(new ExportColumn("Public IP", false, ctx -> nullToEmpty(ctx.device().getPublicIp())));
        }
        if (customerSettings != null) {
            if (Boolean.TRUE.equals(roleSettings.getColumnDisplayedCustom1()) && isNotBlank(customerSettings.getCustomPropertyName1())) {
                columns.add(new ExportColumn(customerSettings.getCustomPropertyName1().trim(), false, ctx -> nullToEmpty(ctx.device().getCustom1())));
            }
            if (Boolean.TRUE.equals(roleSettings.getColumnDisplayedCustom2()) && isNotBlank(customerSettings.getCustomPropertyName2())) {
                columns.add(new ExportColumn(customerSettings.getCustomPropertyName2().trim(), false, ctx -> nullToEmpty(ctx.device().getCustom2())));
            }
            if (Boolean.TRUE.equals(roleSettings.getColumnDisplayedCustom3()) && isNotBlank(customerSettings.getCustomPropertyName3())) {
                columns.add(new ExportColumn(customerSettings.getCustomPropertyName3().trim(), false, ctx -> nullToEmpty(ctx.device().getCustom3())));
            }
        }
        if (columns.isEmpty()) {
            columns.add(new ExportColumn("Device number", false, ctx -> nullToEmpty(ctx.device().getNumber())));
        }
        return columns;
    }

    private static DeviceInfo parseDeviceInfo(String infoJson) {
        if (!isNotBlank(infoJson)) {
            return null;
        }
        try {
            return EXPORT_OBJECT_MAPPER.readValue(infoJson, DeviceInfo.class);
        } catch (Exception e) {
            return null;
        }
    }

    private static String resolveDeviceField(String serverValue, String deviceValue) {
        if (isNotBlank(deviceValue)) {
            return deviceValue.trim();
        }
        return isNotBlank(serverValue) ? serverValue.trim() : "";
    }

    private static String resolveInstalledLauncherVersion(Device device, DeviceInfo info) {
        if (info == null || info.getApplications() == null || !isNotBlank(device.getLauncherPkg())) {
            return "";
        }
        for (Application app : info.getApplications()) {
            if (app != null && device.getLauncherPkg().equals(app.getPkg())) {
                return nullToEmpty(app.getVersion());
            }
        }
        return "";
    }

    private static String formatPermissionsStatus(DeviceInfo info, Configuration cfg) {
        if (info == null || info.getPermissions() == null || info.getPermissions().isEmpty()) {
            return "Unknown";
        }
        if (Boolean.TRUE.equals(info.getKioskMode()) || (cfg != null && Boolean.TRUE.equals(cfg.getPermissive()))) {
            return "OK";
        }
        List<Integer> perms = info.getPermissions();
        int sum = (perms.size() > 0 && perms.get(0) != null ? perms.get(0) : 0)
                + (perms.size() > 1 && perms.get(1) != null ? perms.get(1) : 0)
                + (perms.size() > 2 && perms.get(2) != null ? perms.get(2) : 0);
        if (sum == 3) {
            return "OK";
        }
        return sum == 0 ? "Missing" : "Partial";
    }

    private static String formatInstallationStatus(Configuration cfg, DeviceInfo info, Device device) {
        if (info == null || cfg == null || cfg.getApplications() == null) {
            return "Unknown";
        }
        DeviceApplicationsStatus status = DeviceStatusService.evaluateDeviceApplicationsStatus(
                cfg.getApplications(), info, device);
        return switch (status) {
            case SUCCESS -> "OK";
            case VERSION_MISMATCH -> "Version mismatch";
            case FAILURE -> "Not installed";
        };
    }

    private static String formatFilesStatus(Configuration cfg, DeviceInfo info) {
        if (info == null || cfg == null || cfg.getFiles() == null) {
            return "Unknown";
        }
        DeviceConfigFilesStatus status = DeviceStatusService.evaluateDeviceConfigurationFilesStatus(
                cfg.getFiles(), info);
        return switch (status) {
            case UP_TO_DATE -> "OK";
            case OTHER -> "Outdated";
            case MISSING -> "Missing";
        };
    }

    private static String formatTimestamp(Long ts, DateFormat dateFormat) {
        return ts != null && ts > 0 ? dateFormat.format(new Date(ts)) : "";
    }

    private static String formatBoolean(Boolean value) {
        if (value == null) {
            return "";
        }
        return value ? "Yes" : "No";
    }

    private static boolean isNotBlank(String s) {
        return s != null && !s.isBlank();
    }

    private static String nullToEmpty(String s) {
        return s != null ? s : "";
    }

    // =================================================================================================================
    @Operation(
            summary = "Get the device info by number",
            description = "Get the device info by number"
    )
    @ApiResponse(
            responseCode = "200",
            content = @Content(schema = @Schema(implementation = DeviceListView.class))
    )
    @GET
    @Path("/number/{number}")
    @Produces(MediaType.APPLICATION_JSON)
    public Response getDevice(@PathParam("number") @Parameter(description = "Device number") String number) {
        try {
            Device device = this.deviceDAO.getDeviceByNumber(number);
            DeviceView deviceView = new DeviceView(device);
            return Response.OK(deviceView);
        } catch (SecurityException e) {
            // Another customer's device, or a device outside of the user's groups: the number is in use
            log.error("No access to the device with number: {}", number);
            return Response.DEVICE_EXISTS();
        } catch (Exception e) {
            log.error("Cannot find device by number: " + number);
            return Response.DEVICE_NOT_FOUND_ERROR();
        }
    }

    // =================================================================================================================
    @Operation(
            summary = "Generate a device number",
            description = "Get a number for a new device which is not used by any device"
    )
    @GET
    @Path("/freeNumber")
    @Produces(MediaType.APPLICATION_JSON)
    public Response getFreeDeviceNumber() {
        if (!SecurityContext.get().hasPermission("edit_devices")) {
            log.error("Unauthorized attempt to generate a device number by user {}",
                    SecurityContext.get().getCurrentUserName());
            return Response.PERMISSION_DENIED();
        }
        try {
            // Same format as the numbers of the devices created by default
            if (this.unsecureDAO.isSingleCustomer()) {
                return Response.OK(null, this.deviceDAO.generateDeviceNumber("h", 4));
            }
            Customer customer = this.unsecureDAO.getCustomerByIdUnsecure(
                    SecurityContext.get().getCurrentCustomerId().get());
            return Response.OK(null, this.deviceDAO.generateDeviceNumber(customer.getPrefix(), 3));
        } catch (Exception e) {
            log.error("Failed to generate a device number", e);
            return Response.INTERNAL_ERROR();
        }
    }

    // =================================================================================================================
    /**
     * <p>Gets the list of device ids/names matching the specified string filter for autocompletions.</p>
     *
     * @param filter a filter to be used for filtering the records.
     * @return a response with list of devices matching the specified filter.
     */
    @Operation(
            summary = "Device list for autocompletion",
            description = "Gets the list of device ids/names matching the specified string filter for autocompletions")
    @ApiResponse(
            responseCode = "200",
            content = @Content(
                    array = @ArraySchema(schema = @Schema(implementation = DeviceLookupItem.class))
            )
    )
    @POST
    @Path("/autocomplete")
    @Produces(MediaType.APPLICATION_JSON)
    public Response getDevicesForAutocomplete(
            @Parameter(description = "A filter to be used for filtering the records")
            String filter) {
        try {
            List<DeviceLookupItem> devices = this.deviceDAO.findDevices(filter, 10);
            return Response.OK(devices);
        } catch (Exception e) {
            log.error("Failed to search the devices due to unexpected error. Filter: {}", filter, e);
            return Response.INTERNAL_ERROR();
        }
    }

    // =================================================================================================================
    @Operation(
            summary = "Create or update device",
            description = "Create a new device (if id is not provided) or update existing one otherwise."
    )
    @PUT
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response updateDevice(Device device, @QueryParam("onlyUnreported") boolean onlyUnreported) {
        try {
            final boolean canEditDevices = SecurityContext.get().hasPermission("edit_devices");

            if (!canEditDevices) {
                log.error("Unauthorized attempt to create or edit device",
                        SecurityException.onCustomerDataAccessViolation(device.getId(), "device"));
                return Response.PERMISSION_DENIED();
            }

            if (device.getId() == null && device.getIds() != null) {
                Integer first = deviceDAO.updateDeviceConfigurations(device.getIds(), device.getConfigurationId(), onlyUnreported,
                        target -> pushService.sendSimpleMessage(target, PushMessage.TYPE_CONFIG_UPDATED));
                return onlyUnreported ? Response.OK(first) : Response.OK();
            }

            Device dbDevice;
            try {
                dbDevice = this.deviceDAO.getDeviceByNumber(device.getNumber());
            } catch (SecurityException e) {
                log.error("A different device with same number exists in other organization: {}", device.getNumber());
                return Response.DEVICE_EXISTS();
            }
            if (dbDevice != null && !dbDevice.getId().equals(device.getId())) {
                log.error("A different device with same number exists: {}", dbDevice);
                return Response.DEVICE_EXISTS();
            } else {
                if (device.getId() != null) {
                    dbDevice = this.deviceDAO.getDeviceById(device.getId());
                    if (dbDevice != null) {
                        boolean notify = (dbDevice.getConfigurationId() != null &&
                                !dbDevice.getConfigurationId().equals(device.getConfigurationId())) ||
                                (dbDevice.getOldNumber() == null && device.getOldNumber() != null) ||
                                !new HashSet<>(dbDevice.getGroups() == null ? List.of() : dbDevice.getGroups()).equals(new HashSet<>(
                                        device.getGroups() == null ? List.of() : device.getGroups()));
                        this.deviceDAO.updateDevice(device);
                        if (notify) {
                            this.pushService.sendSimpleMessage(dbDevice, PushMessage.TYPE_CONFIG_UPDATED);
                        }
                    }
                } else {
                    Settings settings = new Settings();
                    if (!unsecureDAO.isSingleCustomer()) {
                        commonDAO.loadCustomerSettings(settings);
                    }
                    if (settings.getDeviceLimit() == 0 || settings.getDeviceCount() < settings.getDeviceLimit()) {
                        device.setLastUpdate(0L);
                        this.deviceDAO.insertDevice(device);
                    } else {
                        log.warn("New device {} not added by customer {} due to the license limit", device.getNumber(),
                                SecurityContext.get().getCurrentCustomerId().get());
                        return Response.ERROR();
                    }
                }

                return Response.OK();
            }
        } catch (SecurityException e) {
            // Configuration of another customer, or a device outside of the user's groups
            log.error("Rejected saving/creating device", e);
            return Response.PERMISSION_DENIED();
        } catch (Exception e) {
            log.error("Unexpected error when saving/creating device", e);
            return Response.ERROR();
        }
    }

    public Response updateDevice(Device device) {
        return updateDevice(device, false);
    }

    // =================================================================================================================
    @Operation(
            summary = "Delete device",
            description = "Delete an existing device"
    )
    @DELETE
    @Path("/{id}")
    @Produces(MediaType.APPLICATION_JSON)
    public Response removeDevice(@PathParam("id")
                                 @Parameter(description = "Device ID", schema = @Schema(type = "integer"))
                                     Integer id) {
        final boolean canEditDevices = SecurityContext.get().hasPermission("edit_devices");

        if (!(canEditDevices)) {
            log.error("Unauthorized attempt to delete device",
                    SecurityException.onCustomerDataAccessViolation(id, "device"));
            return Response.PERMISSION_DENIED();
        }

        this.deviceDAO.removeDeviceById(id);
        return Response.OK();
    }

    // =================================================================================================================
    @Operation(
            summary = "Delete bulk devices",
            description = "Delete multiple devices at once"
    )
    @POST
    @Path("/deleteBulk")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response removeBulkDevices(Device device) {
        final boolean canEditDevices = SecurityContext.get().hasPermission("edit_devices");

        if (!(canEditDevices)) {
            log.error("Unauthorized attempt to delete devices",
                    SecurityException.onCustomerDataAccessViolation(0, "device"));
            return Response.PERMISSION_DENIED();
        }

        if (device.getIds() != null) {
            // Device IDs are transferred in the "ids" parameter
            Iterator it = device.getIds().iterator();

            while (it.hasNext()) {
                Integer id = (Integer) it.next();
                this.deviceDAO.removeDeviceById(id);
            }
        }
        return Response.OK();
    }

    // =================================================================================================================
    @Operation(
            summary = "Set or clear device groups in bulk"
    )
    @POST
    @Path("/groupBulk")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response updateDeviceGroupBulk(DeviceGroupBulkRequest request) {
        if (!SecurityContext.get().hasPermission("edit_devices")) {
            return Response.PERMISSION_DENIED();
        }
        if (request == null || request.getIds() == null) {
            return Response.ERROR("Missing device IDs");
        }
        boolean setAction = "set".equals(request.getAction());
        if (!setAction && !"remove".equals(request.getAction())) {
            return Response.ERROR("Invalid device group action");
        }

        try {
            for (Integer id : request.getIds()) {
                if (id == null) continue;
                Device changed = deviceDAO.changeDeviceGroups(id, request.getGroups(), setAction);
                if (changed != null) {
                    // Group-scoped Device Log rules are part of the synchronized policy.
                    pushService.sendSimpleMessage(changed, PushMessage.TYPE_CONFIG_UPDATED);
                }
            }
            return Response.OK();
        } catch (SecurityException e) {
            return Response.PERMISSION_DENIED();
        }
    }

    // =================================================================================================================
    @Operation(
            summary = "Get device application settings",
            description = "Get application settings set at device level"
    )
    @GET
    @Path("/{id}/applicationSettings")
    @Produces(MediaType.APPLICATION_JSON)
    public Response getDeviceApplicationSettings(@PathParam("id")
                                                 @Parameter(description = "Device ID", schema = @Schema(type = "integer"))
                                                     Integer id) {
        try {
            final List<ApplicationSetting> deviceApplicationSettings = this.deviceDAO.getDeviceApplicationSettings(id);
            return Response.OK(deviceApplicationSettings);
        } catch (Exception e) {
            log.error("Failed to retrieve the application settings for device #{}", id, e);
            return Response.INTERNAL_ERROR();
        }
    }

    // =================================================================================================================
    @Operation(
            summary = "Save device application settings",
            description = "Save application settings set at device level and notify the device"
    )
    @POST
    @Path("/{id}/applicationSettings")
    @Produces(MediaType.APPLICATION_JSON)
    public Response saveDeviceApplicationSettings(@PathParam("id")
                                                  @Parameter(description = "Device ID", schema = @Schema(type = "integer"))
                                                      Integer id,
                                                  List<ApplicationSetting> applicationSettings) {
        final boolean canEditDevices = SecurityContext.get().hasPermission("edit_devices");

        if (!canEditDevices) {
            log.error("Unauthorized attempt to save device application settings",
                    SecurityException.onCustomerDataAccessViolation(id, "device"));
            return Response.PERMISSION_DENIED();
        }
        try {
            this.deviceDAO.saveDeviceApplicationSettings(id, applicationSettings);
            // Let the device reload its configuration with the new settings
            this.pushService.notifyDeviceOnSettingUpdate(id);
            return Response.OK();
        } catch (SecurityException e) {
            log.warn("Unauthorized attempt to save application settings for device #{}: {}", id, e.getMessage());
            return Response.PERMISSION_DENIED();
        } catch (Exception e) {
            log.error("Failed to save the application settings for device #{}", id, e);
            return Response.INTERNAL_ERROR();
        }
    }

    // =================================================================================================================
    @Operation(
            summary = "Notify device on update",
            description = "Sends a notification to device on application settings update"
    )
    @POST
    @Path("/{id}/applicationSettings/notify")
    @Produces(MediaType.APPLICATION_JSON)
    public Response notifyDevicesOnUpdate(@PathParam("id") Integer id) {
        final boolean canEditDevices = SecurityContext.get().hasPermission("edit_devices");

        if (!canEditDevices) {
            log.error("Unauthorized attempt to notify device on application settings update",
                    SecurityException.onCustomerDataAccessViolation(id, "device"));
            return Response.PERMISSION_DENIED();
        }
        try {
            Device device = this.deviceDAO.getDeviceById(id);
            if (device == null) {
                return Response.DEVICE_NOT_FOUND_ERROR();
            }
            this.pushService.sendSimpleMessage(device, PushMessage.TYPE_APP_CONFIG_UPDATED);
            return Response.OK();
        } catch (SecurityException e) {
            log.warn("Unauthorized attempt to notify device #{} on application settings update by user {}",
                    id, SecurityContext.get().getCurrentUserName());
            return Response.PERMISSION_DENIED();
        } catch (Exception e) {
            log.error("Failed to send notification on application settings update to device #{}", id, e);
            return Response.INTERNAL_ERROR();
        }
    }

    // =================================================================================================================
    @Operation(
            summary = "Save device description",
            description = "Updates existing device description"
    )
    @POST
    @Path("/{id}/description")
    @Produces(MediaType.APPLICATION_JSON)
    public Response saveDeviceDescription(@PathParam("id")
                                          @Parameter(description = "Device ID", schema = @Schema(type = "integer"))
                                              Integer deviceId,
                                          String newDeviceDescription) {
        try {
            final boolean canEditDeviceDescription = SecurityContext.get().hasPermission("edit_device_desc");

            if (!canEditDeviceDescription) {
                log.error("Unauthorized attempt to edit device description",
                        SecurityException.onCustomerDataAccessViolation(deviceId, "device"));
                return Response.PERMISSION_DENIED();
            }

            this.deviceDAO.updateDeviceDescription(deviceId, newDeviceDescription);
            return Response.OK();
        } catch (Exception e) {
            log.error("Failed to save the description for device #{}", deviceId, e);
            return Response.INTERNAL_ERROR();
        }
    }
}
