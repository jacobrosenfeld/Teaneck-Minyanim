package com.tbdev.teaneckminyanim.controllers;

import com.tbdev.teaneckminyanim.model.*;
import com.tbdev.teaneckminyanim.security.AdminAction;
import com.tbdev.teaneckminyanim.security.Encrypter;
import com.tbdev.teaneckminyanim.service.*;
import com.tbdev.teaneckminyanim.enums.SettingKey;
import com.tbdev.teaneckminyanim.enums.Nusach;
import com.tbdev.teaneckminyanim.enums.Role;
import com.tbdev.teaneckminyanim.minyan.MinyanDay;
import com.tbdev.teaneckminyanim.minyan.MinyanTime;
import com.tbdev.teaneckminyanim.minyan.MinyanType;
import com.tbdev.teaneckminyanim.minyan.Schedule;
import com.tbdev.teaneckminyanim.service.auth.PasskeyCredentialService;
import com.tbdev.teaneckminyanim.service.auth.MagicLinkService;
import com.tbdev.teaneckminyanim.service.email.WeeklyMinyanReviewEmailScheduler;
import com.tbdev.teaneckminyanim.service.calendar.CalendarImportScheduler;
import com.tbdev.teaneckminyanim.tools.IDGenerator;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import org.springframework.web.servlet.view.RedirectView;

import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static com.tbdev.teaneckminyanim.enums.Role.ADMIN;

@Slf4j
@Controller
public class AdminController {
    @Autowired
    private TNMUserService TNMUserDAO;

    @Autowired
    private OrganizationService organizationService;

    @Autowired
    private LocationService locationDAO;

    @Autowired
    private MinyanService minyanService;

    @Autowired
    private TNMSettingsService tnmsettingsDAO;

    @Autowired
    private VersionService versionService;

    @Autowired
    private ApplicationSettingsService settingsService;

    @Autowired
    private GeocodingService geocodingService;

    @Autowired
    private CalendarMaterializationService calendarMaterializationService;

    @Autowired
    private PasskeyCredentialService passkeyCredentialService;

    @Autowired
    private MagicLinkService magicLinkService;

    @Autowired
    private WeeklyMinyanReviewEmailScheduler weeklyReviewScheduler;

    @Autowired
    private CalendarImportScheduler calendarImportScheduler;

    @Autowired
    private UserManagementService userManagementService;

    @Autowired
    private MinyanAdminService minyanAdminService;

    @Autowired
    private LocationAdminService locationAdminService;

    @Autowired
    private ShulProfileService shulProfileService;

    @ModelAttribute("siteName")
    public String siteName() {
        return settingsService.getSiteName();
    }
    
    @ModelAttribute("supportEmail")
    public String supportEmail() {
        return settingsService.getSupportEmail();
    }

    SimpleDateFormat dateFormat = new SimpleDateFormat("MMMM d, yyyy | hh:mm aa");

    private boolean isAdmin() {
        return SecurityContextHolder.getContext().getAuthentication().getAuthorities().contains(new SimpleGrantedAuthority(ADMIN.getName()));
    }

    private boolean isUser() {
        return SecurityContextHolder.getContext().getAuthentication().getAuthorities().contains(new SimpleGrantedAuthority(Role.USER.getName())) ||
                SecurityContextHolder.getContext().getAuthentication().getAuthorities().contains(new SimpleGrantedAuthority(ADMIN.getName()));
    }

    private TNMUser getCurrentUser() {
        return this.TNMUserDAO.findByName(SecurityContextHolder.getContext().getAuthentication().getName());
    }

    private boolean isSuperAdmin() {
        TNMUser user = getCurrentUser();
        return user != null && user.getOrganizationId() == null && user.role().equals(ADMIN);
    }

    private boolean canAccessOrganization(String orgId) {
        TNMUser user = getCurrentUser();
        return user != null && user.canAccessOrganization(orgId);
    }

    private void requireOrganizationAccess(String orgId) {
        if (!canAccessOrganization(orgId)) {
            throw new AccessDeniedException("You do not have permission to access this shul.");
        }
    }

//    private List<String> getOrganizationsWithAccess() {
//        if (isAdmin()) {
//            return null;
//        } else {
//            return TNMUserDAO.getOrganizationsWithAccess(SecurityContextHolder.getContext().getAuthentication().getName());
//        }
//    }

    /**
     * Geocodes the new address for an org and writes lat/lng only if the address changed
     * or coords are missing. Uses targeted UPDATE to avoid entity-state issues.
     */
    private void geocodeIfAddressChanged(String orgId, String newAddress) {
        Optional<Organization> existing = organizationService.findById(orgId);
        if (existing.isEmpty()) return;
        Organization org = existing.get();
        boolean addressChanged = newAddress != null && !newAddress.equals(org.getAddress());
        boolean missingCoords = org.getLatitude() == null || org.getLongitude() == null;
        if (addressChanged || missingCoords) {
            double[] coords = geocodingService.geocodeAddress(newAddress);
            if (coords != null) {
                organizationService.updateGeocode(orgId, coords[0], coords[1]);
            }
        }
    }

    private void addStandardPageData(ModelAndView mv) {
        mv.addObject("user", getCurrentUser());
        
        // Add all organizations for super admin dropdown (sorted alphabetically)
        if (isSuperAdmin()) {
            List<Organization> organizations = organizationService.getAll();
            organizations.sort(Comparator.comparing(Organization::getName, String.CASE_INSENSITIVE_ORDER));
            mv.addObject("allOrganizations", organizations);
        }

        Date today = new Date();
        dateFormat.setTimeZone(settingsService.getTimeZone());
        mv.getModel().put("date", dateFormat.format(today));
        mv.getModel().put("appVersion", versionService.getVersion());
    }

    /**
     * Verifies that the current user has access to the organization in question and returns it
     */
    private Organization getOrganization(String orgId) throws AccessDeniedException {
        if (orgId == null || orgId.isBlank()) {
            return null;
        }

        requireOrganizationAccess(orgId);
        Optional<Organization> org = organizationService.findById(orgId);
        if (org.isEmpty()) {
            return null;
        } else {
            return org.get();
        }
    }

    private Location getLocation(String locId) throws AccessDeniedException {
        Location location = locationDAO.findById(locId);
        if (location == null) {
            return null;
        } else {
//            verify user has user permissions for this organization
            if (!canAccessOrganization(location.getOrganizationId())) {
                throw new AccessDeniedException("You do not have permission to access this location.");
            } else {
                return location;
            }
        }
    }

    private boolean hasUserPermissions(String orgId) throws Exception {
        Optional<Organization> org = organizationService.findById(orgId);
        if (org.isEmpty()) {
            throw new Exception("Shul not found.");
        } else {
//            verify user has user permissions for this organization
            return canAccessOrganization(org.get().getId());
        }
    }

    @GetMapping("/admin/dashboard")
    public ModelAndView dashbaord() {
        ModelAndView mv = new ModelAndView();
        mv.setViewName("dashboard");

        addStandardPageData(mv);

        return mv;
    }

    @GetMapping("/admin/")
    public RedirectView adminTrailingSlash() {
        return new RedirectView("/admin", true);
    }

    @GetMapping("/admin")
    public ModelAndView admin(@RequestParam(value = "error", required = false) String error,
                              @RequestParam(value = "logout", required = false) boolean logout) {
        if (isSuperAdmin()) {
            return organizations(null, null);
        } else if (isUser()) {
            return minyanim(getCurrentUser().getOrganizationId(), null, null);
        } else {
            ModelAndView mv = new ModelAndView();
            mv.setViewName("admin/login");
            return mv;
//            throw new AccessDeniedException("You don't have permission to view this page.");
        }
    }

    @GetMapping("/admin/organizations")
    public ModelAndView organizations(String successMessage, String errorMessage) {
        if (!isSuperAdmin()) {
            throw new AccessDeniedException("You are not authorized to access this page");
        }

        ModelAndView mv = new ModelAndView();
        mv.setViewName("admin/organizations");
        List<Organization> organizations = organizationService.getAll();
        organizations.sort(Comparator.comparing(Organization::getName, String.CASE_INSENSITIVE_ORDER));
        mv.addObject("organizations", organizations);

        addStandardPageData(mv);

        mv.getModel().put("success", successMessage);
        mv.getModel().put("error", errorMessage);
        return mv;
    }

    @ModelAttribute("settings")
    public List<TNMSettings> settings() {
        // Load and return the settings here
        List<TNMSettings> settings = this.tnmsettingsDAO.getAll();
        Collections.sort(settings, Comparator.comparing(TNMSettings::getId)); // sort by id
        return settings;
    }

    @GetMapping("/admin/settings")
    public ModelAndView settings(String successMessage, String errorMessage) {
        if (!isSuperAdmin()) {
            throw new AccessDeniedException("You are not authorized to access this page");
        }

        ModelAndView mv = new ModelAndView();
        mv.setViewName("admin/settings");
        
        // Get application settings grouped by category
        Map<String, List<com.tbdev.teaneckminyanim.model.ApplicationSettings>> applicationSettingsByCategory = 
                this.settingsService.getSettingsByCategoryExcluding(Set.of("Email"));
        mv.addObject("applicationSettingsByCategory", applicationSettingsByCategory);
        mv.addObject("settingSections", buildSettingsPageSections(applicationSettingsByCategory));
        mv.addObject("emailProvider", this.settingsService.getEmailProvider());
        mv.addObject("importSchedule", calendarImportScheduler.currentView());

        addStandardPageData(mv);

        mv.getModel().put("success", successMessage);
        mv.getModel().put("error", errorMessage);
        return mv;
    }

    @ResponseBody
    @AdminAction("settings.update")
    @PostMapping("/admin/settings/update-field")
    public ResponseEntity<SettingsFieldUpdateResponse> updateSettingsField(
            @RequestParam("settingKey") String settingKey,
            @RequestParam(value = "settingValue", required = false) String settingValue) {
        if (!isSuperAdmin()) {
            throw new AccessDeniedException("You are not authorized to perform this action");
        }

        SettingKey key;
        try {
            key = SettingKey.fromKey(settingKey);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(SettingsFieldUpdateResponse.failure(settingKey, "Unknown setting."));
        }

        if ("Email".equals(key.getCategory())) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(SettingsFieldUpdateResponse.failure(settingKey, "Use Email Settings to update email fields."));
        }

        try {
            if (key.isSensitive() && (settingValue == null || settingValue.isBlank())) {
                log.info("Sensitive application setting left unchanged: {} by user {}",
                        key.getKey(), getCurrentUser().getUsername());
                return ResponseEntity.ok(SettingsFieldUpdateResponse.success(
                        key.getKey(),
                        displaySettingsValue(key, settingsService.getString(key)),
                        "Saved"));
            }

            settingsService.updateSetting(key, settingValue);
            if (key == SettingKey.TIMEZONE) {
                weeklyReviewScheduler.reschedule();
            }
            if (key == SettingKey.TIMEZONE || key == SettingKey.CALENDAR_IMPORT_CRON) {
                calendarImportScheduler.reschedule();
            }

            log.info("Application setting updated: {} = {} by user {}",
                    key.getKey(),
                    key.maskValue(settingValue),
                    getCurrentUser().getUsername());

            return ResponseEntity.ok(SettingsFieldUpdateResponse.success(
                    key.getKey(),
                    displaySettingsValue(key, settingsService.getString(key)),
                    "Saved"));
        } catch (ApplicationSettingsService.ValidationException e) {
            log.warn("Validation error updating setting {}: {}", key.getKey(), e.getMessage());
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(SettingsFieldUpdateResponse.failure(key.getKey(), e.getMessage()));
        } catch (Exception e) {
            log.error("Error updating setting {}: {}", key.getKey(), e.getMessage(), e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(SettingsFieldUpdateResponse.failure(key.getKey(), "Setting could not be saved."));
        }
    }

    private List<SettingsPageSection> buildSettingsPageSections(
            Map<String, List<com.tbdev.teaneckminyanim.model.ApplicationSettings>> settingsByCategory) {
        Map<String, com.tbdev.teaneckminyanim.model.ApplicationSettings> settingsByKey = settingsByCategory.values().stream()
                .flatMap(List::stream)
                .collect(Collectors.toMap(
                        com.tbdev.teaneckminyanim.model.ApplicationSettings::getSettingKey,
                        setting -> setting,
                        (first, second) -> first));

        Map<String, List<SettingsPageField>> fieldsByCategory = new LinkedHashMap<>();
        for (SettingKey key : SettingKey.values()) {
            if ("Email".equals(key.getCategory()) || isCalendarImportScheduleKey(key)) {
                continue;
            }
            com.tbdev.teaneckminyanim.model.ApplicationSettings setting = settingsByKey.get(key.getKey());
            if (setting == null) {
                continue;
            }
            fieldsByCategory
                    .computeIfAbsent(key.getCategory(), ignored -> new ArrayList<>())
                    .add(settingsPageField(key, setting));
        }

        List<String> categoryOrder = settingsCategoryOrder();
        List<SettingsPageSection> sections = new ArrayList<>();
        for (String category : categoryOrder) {
            List<SettingsPageField> fields = fieldsByCategory.get(category);
            if (fields == null || fields.isEmpty()) {
                continue;
            }
            SettingsCategoryMeta meta = settingsCategoryMeta(category);
            sections.add(new SettingsPageSection(
                    slugify(category),
                    meta.title(),
                    meta.description(),
                    meta.icon(),
                    fields));
        }
        fieldsByCategory.forEach((category, fields) -> {
            if (!categoryOrder.contains(category)) {
                SettingsCategoryMeta meta = settingsCategoryMeta(category);
                sections.add(new SettingsPageSection(
                        slugify(category),
                        meta.title(),
                        meta.description(),
                        meta.icon(),
                        fields));
            }
        });
        return sections;
    }

    /** Edited by the dedicated schedule picker on the settings page, not as plain fields. */
    private static boolean isCalendarImportScheduleKey(SettingKey key) {
        return key == SettingKey.CALENDAR_IMPORT_CRON || key == SettingKey.CALENDAR_IMPORT_SCHEDULE_MODE;
    }

    private List<String> settingsCategoryOrder() {
        return List.of(
                "Site Branding & Appearance",
                "Location & Coordinates",
                "Timezone",
                "Mobile Apps",
                "External Services",
                "Calendar Import");
    }

    private SettingsPageField settingsPageField(
            SettingKey key,
            com.tbdev.teaneckminyanim.model.ApplicationSettings setting) {
        List<SettingOption> options = List.of();
        if ("BOOLEAN".equals(setting.getSettingType())) {
            options = List.of(
                    new SettingOption("true", "Enabled"),
                    new SettingOption("false", "Disabled"));
        }

        String inputType = settingsInputType(key, setting.getSettingType());
        String value = key.isSensitive() ? "" : setting.getSettingValue();

        return new SettingsPageField(
                key.getKey(),
                "setting-" + slugify(key.getKey()),
                key.getDisplayName(),
                key.getDescription(),
                inputType,
                inputStep(setting.getSettingType()),
                value,
                displaySettingsValue(key, setting.getSettingValue()),
                key.isSensitive(),
                settingsPlaceholder(key, setting.getSettingType()),
                options,
                !options.isEmpty(),
                "timezone".equals(key.getKey()));
    }

    private SettingsCategoryMeta settingsCategoryMeta(String category) {
        switch (category) {
            case "Site Branding & Appearance":
                return new SettingsCategoryMeta(
                        "Branding",
                        "Control the public site identity, support links, and default brand color.",
                        "fa-palette");
            case "Location & Coordinates":
                return new SettingsCategoryMeta(
                        "Location",
                        "Set the default place used by zmanim and site-wide location calculations.",
                        "fa-location-dot");
            case "Timezone":
                return new SettingsCategoryMeta(
                        "Timezone",
                        "Choose the default timezone used for scheduling and admin timestamps.",
                        "fa-clock");
            case "Mobile Apps":
                return new SettingsCategoryMeta(
                        "Mobile Apps",
                        "Manage App Store and Google Play links surfaced by the public website.",
                        "fa-mobile-screen");
            case "External Services":
                return new SettingsCategoryMeta(
                        "External Services",
                        "Configure third-party service credentials used by shared platform features.",
                        "fa-plug");
            case "Calendar Import":
                return new SettingsCategoryMeta(
                        "Calendar Import",
                        "Tune scheduled imports and cleanup windows for external calendar data.",
                        "fa-calendar-days");
            default:
                return new SettingsCategoryMeta(
                        category,
                        "Manage application-wide configuration values.",
                        "fa-sliders");
        }
    }

    private String settingsInputType(SettingKey key, String settingType) {
        if (key.isSensitive()) {
            return "password";
        }
        if (key == SettingKey.SITE_APP_COLOR) {
            return "color";
        }
        if (key == SettingKey.SITE_SUPPORT_EMAIL) {
            return "email";
        }
        if (key == SettingKey.SITE_ROOT_URL
                || key == SettingKey.MOBILE_IOS_APP_URL
                || key == SettingKey.MOBILE_GOOGLE_PLAY_URL) {
            return "url";
        }
        if ("INTEGER".equals(settingType) || "DOUBLE".equals(settingType)) {
            return "number";
        }
        return "text";
    }

    private String inputStep(String settingType) {
        if ("DOUBLE".equals(settingType)) {
            return "any";
        }
        if ("INTEGER".equals(settingType)) {
            return "1";
        }
        return null;
    }

    private String settingsPlaceholder(SettingKey key, String settingType) {
        if (key.isSensitive()) {
            return "Saved value hidden - enter a new value to replace";
        }
        if (key == SettingKey.SITE_APP_COLOR) {
            return "#275ed8";
        }
        if (key == SettingKey.TIMEZONE) {
            return "America/New_York";
        }
        if (key == SettingKey.CALENDAR_IMPORT_CRON) {
            return "0 0 2 * * SUN";
        }
        if (key == SettingKey.GTM_CONTAINER_ID) {
            return "GTM-XXXXXXX (blank turns Tag Manager off)";
        }
        if ("INTEGER".equals(settingType)) {
            return "30";
        }
        if ("DOUBLE".equals(settingType)) {
            return "40.906871";
        }
        return "Enter value";
    }

    private String displaySettingsValue(SettingKey key, String value) {
        if (value == null || value.isBlank()) {
            return "Not set";
        }
        return key.maskValue(value);
    }

    private String slugify(String value) {
        return value == null
                ? "setting"
                : value.toLowerCase(Locale.ROOT)
                    .replaceAll("[^a-z0-9]+", "-")
                    .replaceAll("(^-|-$)", "");
    }

    public record SettingsPageSection(
            String id,
            String title,
            String description,
            String icon,
            List<SettingsPageField> fields) {
    }

    public record SettingsPageField(
            String key,
            String htmlId,
            String label,
            String description,
            String inputType,
            String step,
            String value,
            String displayValue,
            boolean sensitive,
            String placeholder,
            List<SettingOption> options,
            boolean hasOptions,
            boolean timezone) {
    }

    public record SettingsCategoryMeta(String title, String description, String icon) {
    }

    public record SettingOption(String value, String label) {
    }

    public record SettingsFieldUpdateResponse(boolean success, String key, String displayValue, String message) {
        static SettingsFieldUpdateResponse success(String key, String displayValue, String message) {
            return new SettingsFieldUpdateResponse(true, key, displayValue, message);
        }

        static SettingsFieldUpdateResponse failure(String key, String message) {
            return new SettingsFieldUpdateResponse(false, key, null, message);
        }
    }

    @RequestMapping(value = "/admin/new-organization", method = RequestMethod.GET)
    public ModelAndView addOrganization(boolean success, String error, String inputErrorMessage) {
        if (!isSuperAdmin()) {
            throw new AccessDeniedException("You are not authorized to access this page.");
        }
        ModelAndView mv = new ModelAndView();
        mv.setViewName("admin/new-organization");

        mv.getModel().put("successmessage", success ? "The shul was successfully created." : null);
        mv.getModel().put("errormessage", error);
        mv.getModel().put("inputerrormessage", inputErrorMessage);

        addStandardPageData(mv);

        return mv;
    }

    private ModelAndView organizationFormError(String error, String inputErrorMessage,
                                               Map<String, String> formValues) {
        ModelAndView mv = addOrganization(false, error, inputErrorMessage);
        mv.addObject("formValues", formValues);
        return mv;
    }

    @AdminAction("shul.create")
    @RequestMapping(value = "/admin/create-organization", method = RequestMethod.POST)
    public ModelAndView createOrganization(@RequestParam(value = "name", required = true) String name,
                                           @RequestParam(value = "address", required = true) String address,
                                           @RequestParam(value = "username", required = true) String username,
                                           @RequestParam(value = "email", required = true) String email,
                                           @RequestParam(value = "site-url", required = false) String siteURIString,
                                           @RequestParam(value = "nusach", required = false) String nusachString,
                                           @RequestParam(value = "orgColor", required = true) String orgColor,
                                           @RequestParam(value = "url-slug", required = false) String urlSlug,
                                           @RequestParam(value = "whatsapp", required = false) String whatsapp,
                                           @RequestParam Map<String, String> formValues) {
        if (!isSuperAdmin()) {
            throw new AccessDeniedException("You are not authorized to access this page.");
        }

        if (name.isEmpty() || address.isEmpty() || username.isEmpty() || email.isEmpty() || orgColor.isEmpty()) {
            return organizationFormError("The shul could not be created. Required fields cannot be left blank.",
                    "Required fields cannot be left blank.", formValues);
        }

//        check if username is valid
        String usernameRegex = "^[A-Za-z]\\w{5,29}$";
        Pattern usernamePattern = Pattern.compile(usernameRegex);
        Matcher m = usernamePattern.matcher(username);
        if (!m.matches()) {
            return organizationFormError("The shul could not be created. The username is invalid.",
                    "The username must be 6-30 characters, contain only letters, numbers, or underscores, and start with a letter.", formValues);
        }

//        check if username already exists
        if (TNMUserDAO.findByName(username) != null) {
            return organizationFormError("The shul could not be created. This username is already in use.",
                    "This username is already in use.", formValues);
        }

//        check if email is valid
        String emailRegex = "^[A-Za-z0-9+_.-]+@(.+)$";
        Pattern emailPattern = Pattern.compile(emailRegex);
        Matcher m2 = emailPattern.matcher(email);
        if (!m2.matches()) {
            return organizationFormError("The shul could not be created. This email address is invalid.",
                    "Enter a valid email address.", formValues);
        }
        if (TNMUserDAO.findByNormalizedEmail(email) != null) {
            return organizationFormError("The shul could not be created. This email address is already in use.",
                    "This email address already belongs to an account.", formValues);
        }

//        check if url string is valid
        URI siteURI = null;
        if (siteURIString != null && !siteURIString.isEmpty()) {
            try {
                siteURI = new URI(siteURIString);
            } catch (URISyntaxException e) {
                e.printStackTrace();
                return organizationFormError("The shul could not be created. This website URL is invalid.",
                        "Enter a valid website URL.", formValues);
            }
        }

        Nusach nusach = Nusach.fromString(nusachString);
        if (nusach == null) {
            return organizationFormError("The shul could not be created.", "Choose a valid nusach.", formValues);
        }

        Organization organization = Organization.builder()
                .id(IDGenerator.generateID('O'))
                .name(name)
                .address(address)
                .websiteURIStr(siteURI != null ? siteURI.toString() : null)
                .nusach(nusach)
                .orgColor(orgColor)
                .urlSlug(urlSlug)
                .whatsapp(whatsapp != null && !whatsapp.isEmpty() ? whatsapp : null)
                .enabled(true)
                .build();

        // Ensure organization has a slug (generate from name if not provided)
        organizationService.ensureSlug(organization);

        if  (this.organizationService.save(organization)) {
            // Geocode after save so the record exists in DB before the targeted UPDATE
            double[] createCoords = geocodingService.geocodeAddress(address);
            if (createCoords != null) {
                organizationService.updateGeocode(organization.getId(), createCoords[0], createCoords[1]);
            }

            TNMUser user = TNMUser.builder()
                    .id(IDGenerator.generateID('A'))
                    .username(username)
                    .email(email)
                    .encryptedPassword("!PASSWORDLESS")
                    .organizationId(organization.getId())
                    .roleId(ADMIN.getId())
                    .enabled(true)
                    .build();
            if (this.TNMUserDAO.save(user)) {
                return addOrganization(true, null, null);
            } else {
                if (this.organizationService.delete(organization)) {
                } else {
                }

                return organizationFormError("Sorry, there was an error creating the account.", null, formValues);
            }
        } else {
            return organizationFormError("Sorry, there was an error creating the shul.", null, formValues);
        }
    }

    @RequestMapping(value = "/admin/accounts", method = RequestMethod.GET)
    public ModelAndView accounts(String successMessage, String errorMessage) {
        if (!isSuperAdmin()) {
            throw new AccessDeniedException("You are not authorized to access this page.");
        }

        ModelAndView mv = new ModelAndView();
        mv.setViewName("admin/accounts");

        List<TNMUser> users = this.TNMUserDAO.getAll();
        mv.addObject("accounts", users);
        mv.addObject("organizations", organizationService.getAll());
        Map<String, Integer> passkeyCounts = new HashMap<>();
        users.forEach(user -> passkeyCounts.put(user.getId(), passkeyCredentialService.countStoredPasskeys(user)));
        mv.addObject("passkeyCounts", passkeyCounts);

        Map<String, String> organizationNames = new HashMap<>();
        for (TNMUser user : users) {
            String names = user.getAccessibleOrganizationIds().stream()
                    .map(orgId -> organizationService.findById(orgId).map(Organization::getName).orElse("Unknown shul"))
                    .collect(Collectors.joining(", "));
            organizationNames.put(user.getId(), user.isSuperAdmin() ? "All shuls" : names);
        }
        mv.addObject("organizationNames", organizationNames);

        addStandardPageData(mv);

        if (successMessage != null) mv.getModel().put("successmessage", successMessage);
        if (errorMessage != null) mv.getModel().put("errormessage", errorMessage);

        return mv;
    }

    public ModelAndView account(String id, String successMessage, String errorMessage, String changePasswordError) {
        return accountView(id, successMessage, errorMessage, changePasswordError, false);
    }

    @GetMapping("/admin/account")
    public ModelAndView accountRoute(@RequestParam(value = "id", required = true) String id,
                                     @RequestParam(value = "successMessage", required = false) String successMessage,
                                     @RequestParam(value = "errorMessage", required = false) String errorMessage,
                                     @RequestParam(value = "changePasswordError", required = false) String changePasswordError,
                                     @RequestParam(value = "setupPasskey", required = false, defaultValue = "false") boolean setupPasskey) {
        return accountView(id, successMessage, errorMessage, changePasswordError, setupPasskey);
    }

    private ModelAndView accountView(String id,
                                     String successMessage,
                                     String errorMessage,
                                     String changePasswordError,
                                     boolean setupPasskey) {
        ModelAndView mv = new ModelAndView();
        mv.setViewName("account");
        TNMUser queriedUser = TNMUserDAO.findById(id);
        if (queriedUser == null) throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.NOT_FOUND);
        requireAccountSettingsAccess(getCurrentUser(), queriedUser);
        mv.addObject("queriedaccount", queriedUser);
        List<Organization> associatedOrganizations = queriedUser.getAccessibleOrganizationIds().stream()
                .map(organizationService::findById)
                .flatMap(Optional::stream)
                .sorted(Comparator.comparing(Organization::getName, String.CASE_INSENSITIVE_ORDER))
                .toList();
        mv.addObject("associatedOrganizations", associatedOrganizations);

        addStandardPageData(mv);

        int passkeyCount = passkeyCredentialService.countPasskeys(queriedUser);
        mv.addObject("passkeyCount", passkeyCount);
        mv.addObject("hasPasskeys", passkeyCount > 0);
        mv.addObject("showPasskeySetupPrompt",
                setupPasskey && getCurrentUser() != null && Objects.equals(queriedUser.getId(), getCurrentUser().getId()));
        if (changePasswordError != null) mv.addObject("changePasswordError", changePasswordError);
        if (successMessage != null) mv.addObject("successMessage", successMessage);
        if (errorMessage != null) mv.addObject("mainErrorMessage", errorMessage);

        return mv;
    }

    @AdminAction("account.change-password")
    @PostMapping("/admin/accounts/{accountId}/changepassword")
    public String changeAccountPassword(@PathVariable String accountId,
                                        @RequestParam String password,
                                        @RequestParam String cpassword,
                                        RedirectAttributes redirect) {
        TNMUser targetUser = TNMUserDAO.findById(accountId);
        if (targetUser == null) {
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.NOT_FOUND);
        }

        requireAccountSettingsAccess(getCurrentUser(), targetUser);
        if (!isSuperAdmin() && !Objects.equals(getCurrentUser().getId(), targetUser.getId())) {
            throw new AccessDeniedException("Only super admins can reset another account's sign-in credentials.");
        }

        if (!password.equals(cpassword)) {
            redirect.addFlashAttribute("changePasswordError", "The passwords do not match.");
            return "redirect:/admin/account?id=" + accountId;
        }

        //        check if password is valid
        String passwordRegex = "^(?=.*\\d)(?=.*[a-z])(?=.*[A-Z]).{8,}$";
        Pattern passwordPattern = Pattern.compile(passwordRegex);
        Matcher m3 = passwordPattern.matcher(password);
        if (!m3.matches()) {
            redirect.addFlashAttribute("changePasswordError",
                    "The password must be at least 8 characters and contain an uppercase letter, a lowercase letter, and a number.");
            return "redirect:/admin/account?id=" + accountId;
        }

        try {
            TNMUserDAO.update(
                    TNMUser.builder()
                            .id(targetUser.getId())
                            .username(targetUser.getUsername())
                            .email(targetUser.getEmail())
                            .emailNormalized(targetUser.getEmailNormalized())
                            .encryptedPassword(Encrypter.encrytedPassword(password))
                            .organizationId(targetUser.getOrganizationId())
                            .additionalOrganizationIds(targetUser.getAdditionalOrganizationIds())
                            .roleId(targetUser.getRoleId())
                            .enabled(targetUser.isEnabled())
                            .lastLoginAt(targetUser.getLastLoginAt())
                            .lastLoginMethod(targetUser.getLastLoginMethod())
                            .invitedAt(targetUser.getInvitedAt())
                            .inviteAcceptedAt(targetUser.getInviteAcceptedAt())
                            .authMigrationRequired(targetUser.isAuthMigrationRequired())
                            .weeklyMinyanReviewEmailsEnabled(targetUser.isWeeklyMinyanReviewEmailsEnabled())
                            .build());

            redirect.addFlashAttribute("successMessage", "Successfully updated the account password.");
        } catch (Exception e) {
            redirect.addFlashAttribute("changePasswordError", "Sorry, we ran into an unexpected error.");
        }
        return "redirect:/admin/account?id=" + accountId;
    }

    @GetMapping("/admin/organization")
    public ModelAndView organization(@RequestParam(value = "id", required = false) String id,
                                     String mainSuccessMessage,
                                     String mainErrorMessage,
                                     String updateErrorMessage,
                                     String addAccountErrorMessage) throws Exception {
        ModelAndView mv = new ModelAndView();
        mv.setViewName("admin/organization");

        if (mainSuccessMessage != null && !mainSuccessMessage.isEmpty()) {
            mv.addObject("mainSuccess", mainSuccessMessage);
        }

        if (mainErrorMessage != null && !mainErrorMessage.isEmpty()) {
            mv.addObject("mainError", mainErrorMessage);
        }

        if (updateErrorMessage != null && !updateErrorMessage.isEmpty()) {
            mv.addObject("updateError", updateErrorMessage);
        }

        if (addAccountErrorMessage != null && !addAccountErrorMessage.isEmpty()) {
            mv.addObject("addAccountError", addAccountErrorMessage);
        }

//        check permissions
        if (isUser()) {
            String organizationId = id;
            if (!isSuperAdmin() && (organizationId == null || organizationId.isBlank())) {
                TNMUser user = getCurrentUser();
                organizationId = user != null ? user.getOrganizationId() : null;
            }

            Organization organization = getOrganization(organizationId);
            if (organization == null) {
//                    TODO: HANDLE ERROR CORRECTLY
                throw new Exception("Shul not found.");
            }

            mv.getModel().put("organization", organization);
            List<TNMUser> associatedUsers = this.organizationService.getUsersForOrganization(organization);
            mv.addObject("associatedusers", associatedUsers);
            TNMUser actor = getCurrentUser();
            mv.addObject("manageableAccountIds", associatedUsers.stream()
                    .filter(account -> actor != null && actor.canManageAccount(account))
                    .map(TNMUser::getId)
                    .collect(Collectors.toSet()));
        } else {
            throw new AccessDeniedException("You are not authorized to view this shul.");
        }

        addStandardPageData(mv);

        return mv;
    }

    @AdminAction("shul.update")
    @RequestMapping(value = "/admin/update-organization", method = RequestMethod.POST)
    public ModelAndView updateOrganization(@RequestParam(value = "id", required = true) String id,
                                           @RequestParam(value = "name", required = true) String name,
                                           @RequestParam(value = "address", required = false) String address,
                                           @RequestParam(value = "site-url", required = false) String siteURIString,
                                           @RequestParam(value = "nusach", required = true) String nusachString,
                                           @RequestParam(value = "orgColor", required = true) String orgColor,
                                           @RequestParam(value = "url-slug", required = false) String urlSlug,
                                           @RequestParam(value = "calendar", required = false) String calendar,
                                           @RequestParam(value = "useScrapedCalendar", required = false) Boolean useScrapedCalendar,
                                           @RequestParam(value = "whatsapp", required = false) String whatsapp) throws Exception {

        Organization organization = getOrganization(id);
        if (organization == null) {
            throw new Exception("Shul not found.");
        }
        if (!isUser()) {
            throw new AccessDeniedException("You do not have permission to view this shul.");
        }

        Nusach nusach = Nusach.fromString(nusachString);
        if (nusach == null) {
            return organization(id, null, null, "Invalid nusach type.", null);
        }

        // The form always sends every field, so an absent optional field means "cleared".
        ShulProfileCommand command = new ShulProfileCommand(
                name == null ? "" : name,
                address == null ? "" : address,
                siteURIString == null ? "" : siteURIString,
                nusach,
                orgColor,
                urlSlug == null ? "" : urlSlug,
                whatsapp == null ? "" : whatsapp,
                calendar == null ? "" : calendar,
                useScrapedCalendar != null ? useScrapedCalendar : false);
        try {
            shulProfileService.update(id, command);
        } catch (IllegalArgumentException | IllegalStateException e) {
            return organization(id, null, null, e.getMessage(), null);
        }
        return new ModelAndView(new RedirectView("/admin/organization?id=" + id, true));
    }

    @AdminAction("shul.disable")
    @PostMapping("/admin/disable-organization")
    public ModelAndView disableOrganization(@RequestParam(value = "id") String id,
                                            @RequestParam(value = "rd", required = false) String redirect) throws Exception {
        Optional<Organization> organization = this.organizationService.findById(id);
        if (organization.isEmpty()) {
            return organizations(null, "Sorry, the shul could not be found.");
        }

        if (!canAccessOrganization(organization.get().getId())) {
            throw new AccessDeniedException("You do not have permission to disable this shul.");
        }

        organization.get().setEnabled(false);
        this.organizationService.update(organization.get());

        String safeRedirect = safeAdminRedirect(redirect);
        RedirectView redirectView = new RedirectView(safeRedirect != null ? safeRedirect : "/admin/organization?id=" + id, true);
        return new ModelAndView(redirectView);
    }

    @AdminAction("shul.enable")
    @PostMapping("/admin/enable-organization")
    public ModelAndView enableOrganization(@RequestParam(value = "id") String id,
                                           @RequestParam(value = "rd", required = false) String redirect) throws Exception {
        Optional<Organization> organization = this.organizationService.findById(id);
        if (organization.isEmpty()) {
            return organizations(null, "Sorry, the shul could not be found.");
        }

        if (!canAccessOrganization(organization.get().getId())) {
            throw new AccessDeniedException("You do not have permission to enable this shul.");
        }

        organization.get().setEnabled(true);
        this.organizationService.update(organization.get());

        String safeRedirect = safeAdminRedirect(redirect);
        RedirectView redirectView = new RedirectView(safeRedirect != null ? safeRedirect : "/admin/organization?id=" + id, true);
        return new ModelAndView(redirectView);
    }

    @AdminAction("shul.delete")
    @PostMapping("/admin/delete-organization")
    public ModelAndView deleteOrganization(@RequestParam(value = "id", required = true) String id) throws Exception {
        if (isSuperAdmin()) {
//            get organization and check if it exists
            Optional<Organization> organization = this.organizationService.findById(id);
            if (organization.isEmpty()) {
                return organizations(null, "Sorry, the shul could not be deleted.");
            } else {
                if (organization.get().isEnabled()) {
                    return organization(id, null, "Disable the shul before deleting.", null, null);
                }
                if (this.organizationService.delete(organization.get())) {
                    return organizations("Successfully deleted the shul.", null);
                } else {
                    return organizations(null, "Sorry, the shul could not be deleted.");
                }
            }
        } /*else if (SecurityContextHolder.getContext().getAuthentication().getAuthorities().contains(new SimpleGrantedAuthority(Role.USER.getName()))) {
            String username = SecurityContextHolder.getContext().getAuthentication().getName();
            TNMUser user = this.TNMUserDAO.findByName(username);
            String associatedOrganizationId = user.getOrganizationId();
            if (!associatedOrganizationId.equals(id)) {
                throw new AccessDeniedException("You do not have permission to view this shul.");
            } else {
//                get organization and check if it exists
                Organization organization = this.organizationDAO.findById(id);
                if (organization != null) {
                    if (this.organizationDAO.delete(organization)) {
                        return organizations("Successfully deleted the shul.", null);
                    } else {
                        return organizations(null, "Sorry, the delete failed.");
                    }
                } else {
                    return organizations(null, "Sorry, the shul could not be deleted.");
                }
            }
        }*/ else {
            throw new AccessDeniedException("You do not have permission to delete a shul.");
        }
    }

    @AdminAction("account.delete")
    @PostMapping("/admin/delete-account")
    public ModelAndView deleteAccount(@RequestParam(value = "id", required = true) String id) throws Exception {
        if (!isSuperAdmin() && !isAdmin()) {
            throw new AccessDeniedException("You do not have permission to delete this account.");
        }

        TNMUser account = this.TNMUserDAO.findById(id);
        if (account == null) {
            return accounts(null, "Sorry, the account could not be deleted.");
        }

        requireAccountSettingsAccess(getCurrentUser(), account);
        if (Objects.equals(getCurrentUser().getId(), account.getId())) {
            throw new AccessDeniedException("You cannot disable or delete your own account.");
        }
        if (!isSuperAdmin() && account.isAdmin()) {
            throw new AccessDeniedException("Only super admins can delete a Manager account.");
        }

        if (account.isEnabled()) {
            return account(id, null, "Disable the account before deleting.", null);
        }

        if (this.TNMUserDAO.delete(account)) {
            return accounts("Successfully deleted the account.", null);
        }

        return accounts(null, "Sorry, the account could not be deleted.");
    }

    @AdminAction("account.disable")
    @PostMapping("/admin/account/disable")
    public ModelAndView disableAccount(@RequestParam("id") String id,
                                       @RequestParam(value = "rd", required = false) String redirect) {
        if (!isSuperAdmin() && !isAdmin()) {
            throw new AccessDeniedException("You do not have permission to disable this account.");
        }

        String safeRedirect = safeAdminRedirect(redirect);

        TNMUser account = this.TNMUserDAO.findById(id);
        if (account == null) {
            if (safeRedirect != null) {
                return redirectWithFlash(safeRedirect, "errorMessage", "Account not found.");
            }
            return accounts(null, "Account not found.");
        }

        requireAccountSettingsAccess(getCurrentUser(), account);
        if (Objects.equals(getCurrentUser().getId(), account.getId())) {
            throw new AccessDeniedException("You cannot disable or delete your own account.");
        }

        account.setEnabled(false);
        boolean updated = this.TNMUserDAO.update(account);

        if (safeRedirect != null) {
            return updated
                    ? redirectWithFlash(safeRedirect, "successMessage", "Disabled " + account.getUsername() + ".")
                    : redirectWithFlash(safeRedirect, "errorMessage", "Sorry, " + account.getUsername() + " could not be disabled.");
        }

        return account(id, "Account disabled successfully.", null, null);
    }

    /**
     * Returns {@code rd} only when it is a same-site path inside the admin panel, such as
     * {@code /admin/organization?id=abc}. Absolute URLs, protocol-relative {@code //host} values,
     * backslashes, control characters and paths outside {@code /admin} return {@code null}, so
     * callers fall back to their default page instead of redirecting off-site.
     */
    static String safeAdminRedirect(String rd) {
        if (rd == null || rd.isBlank()) {
            return null;
        }
        String candidate = rd.trim();
        if (!(candidate.equals("/admin") || candidate.startsWith("/admin/") || candidate.startsWith("/admin?"))) {
            return null;
        }
        for (int i = 0; i < candidate.length(); i++) {
            char c = candidate.charAt(i);
            if (c == '\\' || Character.isISOControl(c) || Character.isWhitespace(c)) {
                return null;
            }
        }
        try {
            URI uri = new URI(candidate);
            if (uri.getScheme() != null || uri.getRawAuthority() != null) {
                return null;
            }
            String path = uri.getPath();
            if (path == null || path.contains("/../") || path.endsWith("/..")) {
                return null;
            }
        } catch (URISyntaxException e) {
            return null;
        }
        return candidate;
    }

    /** Redirects to a path already checked by {@link #safeAdminRedirect} and carries one flash message. */
    private ModelAndView redirectWithFlash(String safePath, String key, String message) {
        org.springframework.web.context.request.RequestAttributes attributes =
                org.springframework.web.context.request.RequestContextHolder.getRequestAttributes();
        if (attributes instanceof org.springframework.web.context.request.ServletRequestAttributes servletAttributes) {
            org.springframework.web.servlet.FlashMap flash =
                    org.springframework.web.servlet.support.RequestContextUtils.getOutputFlashMap(servletAttributes.getRequest());
            if (flash != null) {
                flash.put(key, message);
            }
        }
        return new ModelAndView(new RedirectView(safePath, true));
    }

    @AdminAction("account.enable")
    @PostMapping("/admin/account/enable")
    public ModelAndView enableAccount(@RequestParam("id") String id,
                                      @RequestParam(value = "rd", required = false) String redirect) {
        if (!isSuperAdmin() && !isAdmin()) {
            throw new AccessDeniedException("You do not have permission to enable this account.");
        }

        TNMUser account = this.TNMUserDAO.findById(id);
        if (account == null) {
            return accounts(null, "Account not found.");
        }

        requireAccountSettingsAccess(getCurrentUser(), account);

        account.setEnabled(true);
        this.TNMUserDAO.update(account);

        String safeRedirect = safeAdminRedirect(redirect);
        if (safeRedirect != null) {
            return new ModelAndView(new RedirectView(safeRedirect, true));
        }

        return account(id, "Account enabled successfully.", null, null);
    }

    @AdminAction("account.create")
    @PostMapping("/admin/create-account")
    public ModelAndView createAccount(
            @RequestParam(value = "username", required = true) String username,
            @RequestParam(value = "email", required = true) String email,
            @RequestParam(value = "oid", required = true) String organizationId,
            @RequestParam(value = "r", required = false) String roleInitial,
            HttpServletRequest request
    ) throws Exception {
        TNMUser actor = getCurrentUser();
        // Authorize the actor against the requested shul before validating anything else.
        if (actor == null || actor.isDisabled() || !actor.isAdmin() || !actor.canAccessOrganization(organizationId)) {
            throw new AccessDeniedException("You do not have permission to create an account for this shul.");
        }

        String access;
        if ("u".equalsIgnoreCase(roleInitial)) {
            access = "USER";
        } else if ("m".equalsIgnoreCase(roleInitial) || "a".equalsIgnoreCase(roleInitial)) {
            access = "MANAGER";
        } else {
            return organization(organizationId, null, null, null, "Choose User or Manager.");
        }

        TNMUser created;
        try {
            created = userManagementService.createForOrganization(username, email, access, organizationId);
        } catch (IllegalArgumentException e) {
            return organization(organizationId, null, null, null, e.getMessage());
        }

        // Super-admin sends are exempt from public quotas; Manager-triggered sends stay throttled.
        boolean sent = actor.isSuperAdmin()
                ? magicLinkService.sendManagedWelcomeLink(created, request)
                : magicLinkService.sendProfileWelcomeLink(created, request);
        if (!sent) {
            return organization(organizationId, null,
                    "Created " + created.getUsername() + ", but the welcome email could not be sent.", null, null);
        }
        return organization(organizationId,
                "Created " + created.getUsername() + " and sent their welcome email.", null, null, null);
    }

    @AdminAction("account.update")
    @RequestMapping(value = "/admin/update-account", method = RequestMethod.POST)
    public ModelAndView updateAccount(
            @RequestParam(value = "id", required = true) String id,
            @RequestParam(value = "username", required = true) String newUsername,
            @RequestParam(value = "email", required = true) String newEmail,
            @RequestParam(value = "privileges", defaultValue = "0") int roleId,
            HttpServletRequest request
    ) {
        TNMUser userToUpdate = TNMUserDAO.findById(id);
        TNMUser currentUser = getCurrentUser();

        requireAccountSettingsAccess(currentUser, userToUpdate);
        if (roleId != 0 && !Objects.equals(roleId, userToUpdate.getRoleId())) {
            throw new AccessDeniedException("Change permissions from User Management.");
        }
        Role newRole;
        if (roleId == 1) {
            newRole = Role.ADMIN;
        } else if (roleId == 2) {
            newRole = Role.USER;
        } else {
            newRole = userToUpdate.role();
        }

        if (!isAdmin() && !newRole.equals(userToUpdate.role())) {
            throw new AccessDeniedException("You do not have permission to update this information.");
        }

        String normalizedUsername = newUsername == null ? "" : newUsername.trim().toLowerCase(Locale.ROOT);
        String normalizedEmail = TNMUser.normalizeEmail(newEmail);
        if (!normalizedUsername.matches("[a-z][a-z0-9_]{5,29}")) {
            return account(id, null, "Username must be 6–30 letters, numbers or underscores, starting with a letter.", null);
        }
        if (!TNMUser.isValidAccountEmail(normalizedEmail)) {
            return account(id, null, "Enter a valid email address.", null);
        }
        boolean duplicateIdentity = TNMUserDAO.getAll().stream()
                .filter(other -> !Objects.equals(other.getId(), id))
                .anyMatch(other -> normalizedUsername.equalsIgnoreCase(other.getUsername())
                        || normalizedEmail.equals(TNMUser.normalizeEmail(other.getEmail())));
        if (duplicateIdentity) {
            return account(id, null, "That username or email already belongs to another account.", null);
        }


        boolean emailChanged = !Objects.equals(
                TNMUser.normalizeEmail(userToUpdate.getEmail()), normalizedEmail);
        userToUpdate.setUsername(normalizedUsername);
        userToUpdate.setEmail(normalizedEmail);
        userToUpdate.setEmailNormalized(normalizedEmail);
        if (TNMUserDAO.update(userToUpdate)) {
            if (emailChanged) {
                boolean sent = currentUser.isSuperAdmin()
                        ? magicLinkService.sendManagedWelcomeLink(userToUpdate, request)
                        : magicLinkService.sendProfileWelcomeLink(userToUpdate, request);
                if (!sent) {
                    return account(id, null,
                            "The account was updated, but the welcome email could not be sent to the new address.", null);
                }
                return account(id, "Account updated and a welcome email was sent to the new address.", null, null);
            }
            return account(id, "Successfully updated account with username '" + normalizedUsername + "'.", null, null);
        }
        return account(id, null, "Sorry, an error occurred. The account could not be updated.", null);
    }

    @AdminAction("account.notifications")
    @PostMapping("/admin/account/notifications")
    public ModelAndView updateAccountNotifications(
            @RequestParam(value = "id", required = true) String id,
            @RequestParam(value = "weeklyMinyanReviewEmailsEnabled", required = false) Boolean weeklyMinyanReviewEmailsEnabled) {
        TNMUser targetUser = TNMUserDAO.findById(id);
        TNMUser currentUser = getCurrentUser();

        if (targetUser == null || currentUser == null) {
            throw new AccessDeniedException("You do not have permission to update this account.");
        }

        requireAccountSettingsAccess(currentUser, targetUser);

        targetUser.setWeeklyMinyanReviewEmailsEnabled(Boolean.TRUE.equals(weeklyMinyanReviewEmailsEnabled));
        if (TNMUserDAO.update(targetUser)) {
            return account(id, "Notification settings updated.", null, null);
        }

        return account(id, null, "Sorry, notification settings could not be updated.", null);
    }

    private void requireAccountSettingsAccess(TNMUser currentUser, TNMUser targetUser) {
        if (currentUser == null || currentUser.isDisabled() || targetUser == null) {
            throw new AccessDeniedException("You do not have permission to update this account.");
        }
        // A Manager must manage every shul of a User or Manager they edit; Super admins are out of scope.
        if (!currentUser.canManageAccount(targetUser)) {
            throw new AccessDeniedException("You do not have permission to update this account.");
        }
    }

    @AdminAction("settings.update")
    @RequestMapping(value = "/admin/update-settings", method = RequestMethod.POST)
    public ModelAndView updateSettings(
            @RequestParam(value = "setting", required = false) String setting,
            @RequestParam(value = "enabled", required = false) String newEnabled,
            @RequestParam(value = "id", required = true) String id,
            @RequestParam(value = "text", required = false) String newText,
            @RequestParam(value = "type", required = false) String type,
            @RequestParam(value = "expirationDate", required = false) String expirationDate,
            @RequestParam(value = "maxDisplays", required = false) Integer maxDisplays
    ) {
        TNMSettings settingtoUpdate = tnmsettingsDAO.findById(id);
        
        // Validate setting exists
        if (settingtoUpdate == null) {
            return settings("Setting not found with id: " + id, null);
        }

        // Validate expiration date format if provided
        if (expirationDate != null && !expirationDate.isEmpty()) {
            if (!expirationDate.matches("\\d{4}-\\d{2}-\\d{2}")) {
                return settings(null, "Invalid expiration date format. Please use YYYY-MM-DD format.");
            }
            // Validate that the date is actually valid
            try {
                java.time.LocalDate.parse(expirationDate);
            } catch (java.time.format.DateTimeParseException e) {
                return settings(null, "Invalid expiration date. Please enter a valid date.");
            }
        }

        // Validate maxDisplays range if provided
        if (maxDisplays != null) {
            if (maxDisplays < 1 || maxDisplays > 100) {
                return settings(null, "Max displays must be between 1 and 100.");
            }
        }

        TNMSettings settings = new TNMSettings();
        settings.setId(settingtoUpdate.getId());
        settings.setSetting(setting);
        settings.setEnabled(newEnabled);
        settings.setText(newText);
        settings.setType(type);
        settings.setExpirationDate(expirationDate);
        settings.setMaxDisplays(maxDisplays);
        
        // Auto-increment version if text has changed (resets view tracking)
        Long currentVersion = settingtoUpdate.getVersion() != null ? settingtoUpdate.getVersion() : 0L;
        if (newText != null && !newText.equals(settingtoUpdate.getText())) {
            settings.setVersion(currentVersion + 1);
        } else {
            settings.setVersion(currentVersion);
        }
        
        if (tnmsettingsDAO.update(settings)) {
            // return settings ("Successfully updated setting with name '" + settings.getSetting() + "'.", null);
            RedirectView redirectView = new RedirectView("/admin/settings", true);
            return new ModelAndView(redirectView);
        } else {
            return settings(null, "Sorry, an error occurred. The setting could not be updated.");
        }
    }
    
    @AdminAction("application-setting.update")
    @RequestMapping(value = "/admin/settings/update-application-setting", method = RequestMethod.POST)
    public ModelAndView updateApplicationSetting(
            @RequestParam("settingKey") String settingKey,
            @RequestParam("settingValue") String settingValue) {
        
        if (!isSuperAdmin()) {
            throw new AccessDeniedException("You are not authorized to perform this action");
        }

        try {
            if (settingsService.isSensitiveSetting(settingKey)
                    && (settingValue == null || settingValue.isBlank())) {
                log.info("Sensitive application setting left unchanged: {} by user {}",
                        settingKey, getCurrentUser().getUsername());
                return settings("Application setting left unchanged.", null);
            }

            // Update the setting
            settingsService.updateSettingByKey(settingKey, settingValue);
            rescheduleCalendarImportIfNeeded(settingKey);
            
            log.info("Application setting updated: {} = {} by user {}", 
                    settingKey,
                    settingsService.safeValueForLog(settingKey, settingValue),
                    getCurrentUser().getUsername());
            
            return settings("Application setting updated successfully!", null);
            
        } catch (com.tbdev.teaneckminyanim.service.ApplicationSettingsService.ValidationException e) {
            log.warn("Validation error updating setting {}: {}", settingKey, e.getMessage());
            return settings(null, "Validation error: " + e.getMessage());
        } catch (Exception e) {
            log.error("Error updating setting {}: {}", settingKey, e.getMessage(), e);
            return settings(null, "Error updating setting: " + e.getMessage());
        }
    }

    private void rescheduleCalendarImportIfNeeded(String settingKey) {
        if (SettingKey.CALENDAR_IMPORT_CRON.getKey().equals(settingKey)
                || SettingKey.TIMEZONE.getKey().equals(settingKey)) {
            calendarImportScheduler.reschedule();
        }
    }

    @RequestMapping(value = "/admin/org/{organizationId}/dashboard", method = RequestMethod.GET)
    public RedirectView orgDashboard(@PathVariable String organizationId) {
        requireOrganizationAccess(organizationId);
        // Redirect to minyanim page for now (we can create a proper dashboard later)
        return new RedirectView("/admin/" + organizationId + "/minyanim");
    }

    @RequestMapping(value = "/admin/org/{organizationId}/minyanim", method = RequestMethod.GET)
    public RedirectView orgMinyanim(@PathVariable String organizationId, 
                                    @RequestParam(required = false) String successMessage, 
                                    @RequestParam(required = false) String errorMessage) {
        requireOrganizationAccess(organizationId);
        String redirectUrl = "/admin/" + organizationId + "/minyanim";
        if (successMessage != null || errorMessage != null) {
            redirectUrl += "?";
            if (successMessage != null) redirectUrl += "successMessage=" + successMessage;
            if (errorMessage != null) {
                if (successMessage != null) redirectUrl += "&";
                redirectUrl += "errorMessage=" + errorMessage;
            }
        }
        return new RedirectView(redirectUrl);
    }

    @RequestMapping(value = "/admin/org/{oid}/locations", method = RequestMethod.GET)
    public RedirectView orgLocations(@PathVariable String oid, 
                                     @RequestParam(required = false) String successMessage, 
                                     @RequestParam(required = false) String errorMessage) {
        requireOrganizationAccess(oid);
        String redirectUrl = "/admin/" + oid + "/locations";
        if (successMessage != null || errorMessage != null) {
            redirectUrl += "?";
            if (successMessage != null) redirectUrl += "successMessage=" + successMessage;
            if (errorMessage != null) {
                if (successMessage != null) redirectUrl += "&";
                redirectUrl += "errorMessage=" + errorMessage;
            }
        }
        return new RedirectView(redirectUrl);
    }

    @RequestMapping(value = "/admin/org/{orgId}/calendar-entries", method = RequestMethod.GET)
    public RedirectView orgCalendarEntries(@PathVariable String orgId,
                                           @RequestParam(required = false) String successMessage,
                                           @RequestParam(required = false) String errorMessage,
                                           @RequestParam(required = false) String sortBy,
                                           @RequestParam(required = false) String sortDir,
                                           @RequestParam(required = false) String filterClassification,
                                           @RequestParam(required = false) String filterEnabled,
                                           @RequestParam(required = false) String searchText,
                                           @RequestParam(required = false) String startDate,
                                           @RequestParam(required = false) String endDate,
                                           @RequestParam(required = false) Boolean showNonMinyan) {
        requireOrganizationAccess(orgId);
        // Build redirect URL with all parameters
        StringBuilder redirectUrl = new StringBuilder("/admin/" + orgId + "/calendar-entries?");
        boolean hasParam = false;
        
        if (successMessage != null) {
            redirectUrl.append("successMessage=").append(successMessage);
            hasParam = true;
        }
        if (errorMessage != null) {
            if (hasParam) redirectUrl.append("&");
            redirectUrl.append("errorMessage=").append(errorMessage);
            hasParam = true;
        }
        if (sortBy != null) {
            if (hasParam) redirectUrl.append("&");
            redirectUrl.append("sortBy=").append(sortBy);
            hasParam = true;
        }
        if (sortDir != null) {
            if (hasParam) redirectUrl.append("&");
            redirectUrl.append("sortDir=").append(sortDir);
            hasParam = true;
        }
        if (filterClassification != null) {
            if (hasParam) redirectUrl.append("&");
            redirectUrl.append("filterClassification=").append(filterClassification);
            hasParam = true;
        }
        if (filterEnabled != null) {
            if (hasParam) redirectUrl.append("&");
            redirectUrl.append("filterEnabled=").append(filterEnabled);
            hasParam = true;
        }
        if (searchText != null) {
            if (hasParam) redirectUrl.append("&");
            redirectUrl.append("searchText=").append(searchText);
            hasParam = true;
        }
        if (startDate != null) {
            if (hasParam) redirectUrl.append("&");
            redirectUrl.append("startDate=").append(startDate);
            hasParam = true;
        }
        if (endDate != null) {
            if (hasParam) redirectUrl.append("&");
            redirectUrl.append("endDate=").append(endDate);
            hasParam = true;
        }
        if (showNonMinyan != null) {
            if (hasParam) redirectUrl.append("&");
            redirectUrl.append("showNonMinyan=").append(showNonMinyan);
        }
        
        return new RedirectView(redirectUrl.toString());
    }

    @RequestMapping(value = "/admin/{oid}/locations", method = RequestMethod.GET)
    public ModelAndView locations(@PathVariable(value = "oid") String oid, String successMessage, String errorMessage) {
        Organization organization = getOrganization(oid);
        if (organization == null) {
            throw new AccessDeniedException("Shul not found.");
        }
        String oidToUse = organization.getId();

        ModelAndView mv = new ModelAndView("admin/locations");
        mv.addObject("locations", locationDAO.findMatching(oidToUse));

        TNMUser currentUser = getCurrentUser();
        mv.addObject("user", currentUser);

        mv.addObject("organization", organization);

        addStandardPageData(mv);

        mv.addObject("successmessage", successMessage);
        mv.addObject("errormessage", errorMessage);

        return mv;
    }

    @AdminAction("location.create")
    @PostMapping("/admin/create-location")
    public ModelAndView createLocation(@RequestParam(value = "name", required = true) String name, @RequestParam(value = "oid", required = true) String organizationId) {
        Organization organization = getOrganization(organizationId);
        if (organization == null) {
            throw new AccessDeniedException("Shul not found.");
        }

        try {
            // LocationAdminService checks shul access, validates the name and saves.
            Location location = locationAdminService.create(organization.getId(), name);
            return locations(organization.getId(),"Successfully created location '" + location.getName() + ".'", null);
        } catch (IllegalArgumentException e) {
            return locations(organization.getId(), null, e.getMessage());
        } catch (IllegalStateException e) {
            return locations(organization.getId(),null, "Sorry, an error occurred. The location could not be created.");
        }
    }

    @AdminAction("location.update")
    @RequestMapping(value = "/admin/update-location", method = RequestMethod.POST)
    public ModelAndView updateLocation(
            @RequestParam(value = "id", required = true) String id,
            @RequestParam(value = "name", required = true) String newName) {
        Location locationToUpdate = locationDAO.findById(id);
        if (locationToUpdate == null) {
            throw new AccessDeniedException("Location not found.");
        }
        if (!canAccessOrganization(locationToUpdate.getOrganizationId())) {
            throw new AccessDeniedException("You do not have permission to update a location for this shul.");
        }

        String organizationId = locationToUpdate.getOrganizationId();

        try {
            // LocationAdminService checks shul access, validates the name, saves and syncs the calendar.
            Location location = locationAdminService.update(organizationId, id, newName);
            return locations(organizationId, "Successfully updated location '" + location.getName() + ".'", null);
        } catch (IllegalArgumentException e) {
            return locations(organizationId, null, e.getMessage());
        } catch (IllegalStateException e) {
            return locations(organizationId, null, "Sorry, an error occurred. The location could not be updated.");
        }
    }

    @AdminAction("location.delete")
    @PostMapping("/admin/delete-location")
    public ModelAndView deleteLocation(@RequestParam(value = "id", required = true) String id) {
        Location locationToDelete = locationDAO.findById(id);
        if (locationToDelete == null) {
            throw new AccessDeniedException("Location not found.");
        }
        String organizationId = locationToDelete.getOrganizationId();
        if (!canAccessOrganization(locationToDelete.getOrganizationId())) {
            throw new AccessDeniedException("You do not have permission to delete a location for this shul.");
        }

        if (locationDAO.delete(locationToDelete)) {
            return locations(organizationId, "Successfully deleted location '" + locationToDelete.getName() + ".'", null);
        } else {
            return locations(organizationId, null, "Sorry, an error occurred. The location could not be deleted.");
        }
    }

    @GetMapping("/admin/{organizationId}/minyanim")
    public ModelAndView minyanim(@PathVariable String organizationId, String successMessage, String errorMessage) {
        ModelAndView mv = new ModelAndView("minyanschedule");

        if (!isUser()) {
            throw new AccessDeniedException("You do not have permission to view this page.");
        }

        Organization organization = getOrganization(organizationId);
        if (organization == null) {
            throw new AccessDeniedException("Shul not found.");
        }
        String oidToUse = organization.getId();

        List<Minyan> minyanim = minyanService.findMatching(oidToUse);
//        minyanim.stream().filter(m -> m.getType() == MinyanType.SHACHARIS);

//        get elements from list that are shacharis
//        List<Minyan> shacharisMinyanim = new ArrayList<>();
//        for (Minyan m : minyanim) {
//            if (m.getType().equals("shacharis")) {
//                shacharisMinyanim.add(m);
//            }
//        }
        List<Minyan> shacharisMinyanim = minyanim.stream().filter(m -> m.getType().isShacharis()).collect(Collectors.toList());
        mv.addObject("shacharisminyanim", shacharisMinyanim);
        Map<String, HashMap<MinyanDay, MinyanTime>> shacharisTimes = new HashMap<>();
        for (Minyan m : shacharisMinyanim) {
            shacharisTimes.put(m.getId(), m.getSchedule().getMappedSchedule());
        }

        List<Minyan> minchaMinyanim = minyanim.stream().filter(m -> m.getType().equals(MinyanType.MINCHA)).collect(Collectors.toList());
        mv.addObject("minchaminyanim", minchaMinyanim);
        Map<String, HashMap<MinyanDay, MinyanTime>> minchaTimes = new HashMap<>();
        for (Minyan m : minchaMinyanim) {
            minchaTimes.put(m.getId(), m.getSchedule().getMappedSchedule());
        }

        List<Minyan> maarivMinyanim = minyanim.stream().filter(m -> m.getType().equals(MinyanType.MAARIV)).collect(Collectors.toList());
        mv.addObject("maarivminyanim", maarivMinyanim);
        Map<String, HashMap<MinyanDay, MinyanTime>> maarivTimes = new HashMap<>();
        for (Minyan m : maarivMinyanim) {
            maarivTimes.put(m.getId(), m.getSchedule().getMappedSchedule());
        }

        List<Minyan> selichosMinyanim = minyanim.stream().filter(m -> m.getType().equals(MinyanType.SELICHOS)).collect(Collectors.toList());
        mv.addObject("selichosminyanim", selichosMinyanim);
        Map<String, HashMap<MinyanDay, MinyanTime>> selichosTimes = new HashMap<>();
        for (Minyan m : selichosMinyanim) {
            selichosTimes.put(m.getId(), m.getSchedule().getMappedSchedule());
        }

        List<Minyan> megilaMinyanim = minyanim.stream().filter(m -> m.getType().equals(MinyanType.MEGILA_READING)).collect(Collectors.toList());
        mv.addObject("megilaminyanim", megilaMinyanim);
        Map<String, HashMap<MinyanDay, MinyanTime>> megilaTimes = new HashMap<>();
        for (Minyan m : megilaMinyanim) {
            megilaTimes.put(m.getId(), m.getSchedule().getMappedSchedule());
        }

        int totalMinyanCount = shacharisMinyanim.size()
                + minchaMinyanim.size()
                + maarivMinyanim.size()
                + selichosMinyanim.size()
                + megilaMinyanim.size();
        mv.addObject("totalMinyanCount", totalMinyanCount);
        mv.addObject("hasMinyanim", totalMinyanCount > 0);

        mv.addObject("shacharistimes", shacharisTimes);
        mv.addObject("minchatimes", minchaTimes);
        mv.addObject("maarivtimes", maarivTimes);
        mv.addObject("selichostimes", selichosTimes);
        mv.addObject("megilatimes", megilaTimes);

        mv.addObject("Day", MinyanDay.class);

        Map<String, String> locationNames = new HashMap<>();
        for (Minyan minyan : minyanim) {
            Location location = this.locationDAO.findById(minyan.getLocationId());
            String locationDisplayName = location == null ? "" : location.getName();
            locationNames.put(minyan.getId(), locationDisplayName);
        }
        mv.addObject("locationnames", locationNames);

        mv.addObject("organization", organization);

        mv.addObject("successmessage", successMessage);
        mv.addObject("errormessage", errorMessage);

        addStandardPageData(mv);

        return mv;
    }

    @GetMapping("/admin/{organizationId}/minyanim/printable")
    public ModelAndView printableMinyanim(@PathVariable String organizationId, 
                                        @RequestParam(value = "types", required = false) String[] selectedTypes,
                                        @RequestParam(value = "locations", required = false) String[] selectedLocations) {
        ModelAndView mv = new ModelAndView("printable-schedule");

        if (!isUser()) {
            throw new AccessDeniedException("You do not have permission to view this page.");
        }

        Organization organization = getOrganization(organizationId);
        if (organization == null) {
            throw new AccessDeniedException("Shul not found.");
        }
        String oidToUse = organization.getId();

        List<Minyan> allMinyanim = minyanService.findMatching(oidToUse);
        List<Minyan> filteredMinyanim = allMinyanim.stream()
            .filter(m -> m.isEnabled()) // Only show enabled minyanim
            .collect(Collectors.toList());

        // Apply type filters if specified
        if (selectedTypes != null && selectedTypes.length > 0) {
            Set<String> typeSet = Arrays.stream(selectedTypes).collect(Collectors.toSet());
            filteredMinyanim = filteredMinyanim.stream()
                .filter(m -> typeSet.contains(m.getType().toString()))
                .collect(Collectors.toList());
        }

        // Apply location filters if specified
        if (selectedLocations != null && selectedLocations.length > 0) {
            Set<String> locationSet = Arrays.stream(selectedLocations).collect(Collectors.toSet());
            filteredMinyanim = filteredMinyanim.stream()
                .filter(m -> locationSet.contains(m.getLocationId()))
                .collect(Collectors.toList());
        }

        // Group minyanim by type for organized display
        List<Minyan> shacharisMinyanim = filteredMinyanim.stream()
            .filter(m -> m.getType().isShacharis())
            .collect(Collectors.toList());
        List<Minyan> minchaMinyanim = filteredMinyanim.stream()
            .filter(m -> m.getType().equals(MinyanType.MINCHA))
            .collect(Collectors.toList());
        List<Minyan> maarivMinyanim = filteredMinyanim.stream()
            .filter(m -> m.getType().equals(MinyanType.MAARIV))
            .collect(Collectors.toList());

        mv.addObject("shacharisminyanim", shacharisMinyanim);
        mv.addObject("minchaminyanim", minchaMinyanim);
        mv.addObject("maarivminyanim", maarivMinyanim);

        // Create time maps for each type
        Map<String, HashMap<MinyanDay, MinyanTime>> shacharisTimes = new HashMap<>();
        for (Minyan m : shacharisMinyanim) {
            shacharisTimes.put(m.getId(), m.getSchedule().getMappedSchedule());
        }
        Map<String, HashMap<MinyanDay, MinyanTime>> minchaTimes = new HashMap<>();
        for (Minyan m : minchaMinyanim) {
            minchaTimes.put(m.getId(), m.getSchedule().getMappedSchedule());
        }
        Map<String, HashMap<MinyanDay, MinyanTime>> maarivTimes = new HashMap<>();
        for (Minyan m : maarivMinyanim) {
            maarivTimes.put(m.getId(), m.getSchedule().getMappedSchedule());
        }

        mv.addObject("shacharistimes", shacharisTimes);
        mv.addObject("minchatimes", minchaTimes);
        mv.addObject("maarivtimes", maarivTimes);
        mv.addObject("Day", MinyanDay.class);

        // Add location names
        Map<String, String> locationNames = new HashMap<>();
        for (Minyan minyan : filteredMinyanim) {
            Location location = this.locationDAO.findById(minyan.getLocationId());
            String locationDisplayName = location == null ? "" : location.getName();
            locationNames.put(minyan.getId(), locationDisplayName);
        }
        mv.addObject("locationnames", locationNames);

        // Add organization and filter options for the filter form
        mv.addObject("organization", organization);
        mv.addObject("alllocations", locationDAO.findMatching(oidToUse));
        mv.addObject("selectedTypes", selectedTypes);
        mv.addObject("selectedLocations", selectedLocations);

        addStandardPageData(mv);
        return mv;
    }

    //    enable and disable pages
    @AdminAction("minyan.enable")
    @PostMapping("/admin/minyanim/{id}/enable")
    public ModelAndView enableMinyan(@PathVariable String id, @RequestParam(value = "rd", required = false) String rd) {
        Minyan minyan = minyanService.findById(id);
        if (minyan == null) {
            throw new IllegalArgumentException("Invalid minyan ID.");
        }

        // MinyanAdminService checks shul access, saves, and syncs the materialized calendar.
        try {
            minyanAdminService.setEnabled(minyan.getOrganizationId(), id, true);
        } catch (MinyanAdminService.MinyanNotFoundException e) {
            throw new IllegalArgumentException("Invalid minyan ID.");
        }

        ModelAndView mv = new ModelAndView();
        String safeRedirect = safeAdminRedirect(rd);
        if (safeRedirect != null) {
            mv.setViewName("redirect:" + safeRedirect);
        } else {
            mv.setViewName("redirect:/admin/" + minyan.getOrganizationId() + "/minyanim");
        }
        return mv;
    }

    @AdminAction("minyan.disable")
    @PostMapping("/admin/minyanim/{id}/disable")
    public ModelAndView disableMinyan(@PathVariable String id, @RequestParam(value = "rd", required = false) String rd) {
        Minyan minyan = minyanService.findById(id);
        if (minyan == null) {
            throw new IllegalArgumentException("Invalid minyan ID.");
        }

        // MinyanAdminService checks shul access, saves, and syncs the materialized calendar.
        try {
            minyanAdminService.setEnabled(minyan.getOrganizationId(), id, false);
        } catch (MinyanAdminService.MinyanNotFoundException e) {
            throw new IllegalArgumentException("Invalid minyan ID.");
        }

        ModelAndView mv = new ModelAndView();
        String safeRedirect = safeAdminRedirect(rd);
        if (safeRedirect != null) {
            mv.setViewName("redirect:" + safeRedirect);
        } else {
            mv.setViewName("redirect:/admin/" + minyan.getOrganizationId() + "/minyanim");
        }
        return mv;
    }

    @GetMapping("/admin/{orgId}/minyanim/new")
    public ModelAndView newMinyan(@PathVariable String orgId) throws AccessDeniedException {
        Organization org = this.getOrganization(orgId);

        ModelAndView mv = new ModelAndView();
        mv.setViewName("admin/minyanim/new");

//        add locations to mv
        mv.addObject("locations", locationDAO.findMatching(orgId));
        mv.addObject("organization", org);
        addStandardPageData(mv);

        return mv;
    }

    @AdminAction("minyan.create")
    @PostMapping("/admin/{orgId}/minyanim/create")
    public ModelAndView createMinyan(@PathVariable String orgId,
                                     @RequestParam(value = "type", required = false) String type,
                                     @RequestParam(value = "location", required = false) String locationId,
                                     @RequestParam(value = "sunday-time-type", required = true) String sundayTimeType,
                                     @RequestParam(value = "sunday-fixed-time", required = false) String sundayTimeString,
                                     @RequestParam(value = "sunday-zman", required = false) String sundayZman,
                                     @RequestParam(value = "sunday-zman-offset", required = false) Integer sundayZmanOffset,
                                     @RequestParam(value = "monday-time-type", required = true) String mondayTimeType,
                                     @RequestParam(value = "monday-fixed-time", required = false) String mondayTimeString,
                                     @RequestParam(value = "monday-zman", required = false) String mondayZman,
                                     @RequestParam(value = "monday-zman-offset", required = false) Integer mondayZmanOffset,
                                     @RequestParam(value = "tuesday-time-type", required = true) String tuesdayTimeType,
                                     @RequestParam(value = "tuesday-fixed-time", required = false) String tuesdayTimeString,
                                     @RequestParam(value = "tuesday-zman", required = false) String tuesdayZman,
                                     @RequestParam(value = "tuesday-zman-offset", required = false) Integer tuesdayZmanOffset,
                                     @RequestParam(value = "wednesday-time-type", required = true) String wednesdayTimeType,
                                     @RequestParam(value = "wednesday-fixed-time", required = false) String wednesdayTimeString,
                                     @RequestParam(value = "wednesday-zman", required = false) String wednesdayZman,
                                     @RequestParam(value = "wednesday-zman-offset", required = false) Integer wednesdayZmanOffset,
                                     @RequestParam(value = "thursday-time-type", required = true) String thursdayTimeType,
                                     @RequestParam(value = "thursday-fixed-time", required = false) String thursdayTimeString,
                                     @RequestParam(value = "thursday-zman", required = false) String thursdayZman,
                                     @RequestParam(value = "thursday-zman-offset", required = false) Integer thursdayZmanOffset,
                                     @RequestParam(value = "friday-time-type", required = true) String fridayTimeType,
                                     @RequestParam(value = "friday-fixed-time", required = false) String fridayTimeString,
                                     @RequestParam(value = "friday-zman", required = false) String fridayZman,
                                     @RequestParam(value = "friday-zman-offset", required = false) Integer fridayZmanOffset,
                                     @RequestParam(value = "shabbos-time-type", required = true) String shabbosTimeType,
                                     @RequestParam(value = "shabbos-fixed-time", required = false) String shabbosTimeString,
                                     @RequestParam(value = "shabbos-zman", required = false) String shabbosZman,
                                     @RequestParam(value = "shabbos-zman-offset", required = false) Integer shabbosZmanOffset,
                                     @RequestParam(value = "rc-time-type", required = true) String rcTimeType,
                                     @RequestParam(value = "rc-fixed-time", required = false) String rcTimeString,
                                     @RequestParam(value = "rc-zman", required = false) String rcZman,
                                     @RequestParam(value = "rc-zman-offset", required = false) Integer rcZmanOffset,
                                     @RequestParam(value = "yt-time-type", required = true) String ytTimeType,
                                     @RequestParam(value = "yt-fixed-time", required = false) String ytTimeString,
                                     @RequestParam(value = "yt-zman", required = false) String ytZman,
                                     @RequestParam(value = "yt-zman-offset", required = false) Integer ytZmanOffset,
                                     @RequestParam(value = "chanuka-time-type", required = true) String chanukaTimeType,
                                     @RequestParam(value = "chanuka-fixed-time", required = false) String chanukaTimeString,
                                     @RequestParam(value = "chanuka-zman", required = false) String chanukaZman,
                                     @RequestParam(value = "chanuka-zman-offset", required = false) Integer chanukaZmanOffset,
                                     @RequestParam(value = "rcc-time-type", required = true) String rccTimeType,
                                     @RequestParam(value = "rcc-fixed-time", required = false) String rccTimeString,
                                     @RequestParam(value = "rcc-zman", required = false) String rccZman,
                                     @RequestParam(value = "rcc-zman-offset", required = false) Integer rccZmanOffset,
                                     @RequestParam(value = "nusach", required = false) String nusachString,
                                     @RequestParam(value = "notes", required = false) String notes,
                                     @RequestParam(value = "whatsapp", required = false) String whatsapp,
                                     @RequestParam(value = "enabled", required = false) String enabledString,
                                     @RequestParam(value = "return", required = false) boolean returnAndRefill) throws Exception {

//        get and verify organization
        Organization organization = getOrganization(orgId);
        if (organization == null) {
            throw new Exception("Shul not found.");
        }

        ModelAndView mv = newMinyan(orgId);

//        verify minyan type
        MinyanType minyanType = MinyanType.fromString(type);
        if (minyanType == null) {
            mv.addObject("errormessage", "Sorry, there was an error creating the minyan. Please try again. (M01)");
            return mv;
        }

        //        create minyan times
        Map<MinyanDay, MinyanTime> slots = new EnumMap<>(MinyanDay.class);
        try {
            slots.put(MinyanDay.SUNDAY, MinyanTime.fromFormData(sundayTimeType, sundayTimeString, sundayZman, sundayZmanOffset));
            slots.put(MinyanDay.MONDAY, MinyanTime.fromFormData(mondayTimeType, mondayTimeString, mondayZman, mondayZmanOffset));
            slots.put(MinyanDay.TUESDAY, MinyanTime.fromFormData(tuesdayTimeType, tuesdayTimeString, tuesdayZman, tuesdayZmanOffset));
            slots.put(MinyanDay.WEDNESDAY, MinyanTime.fromFormData(wednesdayTimeType, wednesdayTimeString, wednesdayZman, wednesdayZmanOffset));
            slots.put(MinyanDay.THURSDAY, MinyanTime.fromFormData(thursdayTimeType, thursdayTimeString, thursdayZman, thursdayZmanOffset));
            slots.put(MinyanDay.FRIDAY, MinyanTime.fromFormData(fridayTimeType, fridayTimeString, fridayZman, fridayZmanOffset));
            slots.put(MinyanDay.SHABBOS, MinyanTime.fromFormData(shabbosTimeType, shabbosTimeString, shabbosZman, shabbosZmanOffset));
            slots.put(MinyanDay.ROSH_CHODESH, MinyanTime.fromFormData(rcTimeType, rcTimeString, rcZman, rcZmanOffset));
            slots.put(MinyanDay.YOM_TOV, MinyanTime.fromFormData(ytTimeType, ytTimeString, ytZman, ytZmanOffset));
            slots.put(MinyanDay.CHANUKA, MinyanTime.fromFormData(chanukaTimeType, chanukaTimeString, chanukaZman, chanukaZmanOffset));
            slots.put(MinyanDay.ROSH_CHODESH_CHANUKA, MinyanTime.fromFormData(rccTimeType, rccTimeString, rccZman, rccZmanOffset));
        } catch (IllegalArgumentException | NullPointerException e) {
            mv.addObject("errormessage", "Sorry, one of the times could not be read. Please check the times and try again. (M04)");
            return mv;
        }

//        nusach is optional: a missing value uses the shul's nusach (MinyanAdminService)
        Nusach nusach = null;
        if (nusachString != null && !nusachString.isBlank()) {
            nusach = Nusach.fromString(nusachString.trim());
            if (nusach == null) {
                mv.addObject("errormessage", "Invalid or missing Nusach value. Please provide a valid Nusach. (M02)");
                return mv;
            }
        }

        boolean enabled;
        if (enabledString != null && !enabledString.isEmpty()) {
            if (enabledString.equals("on")) {
                enabled = true;
            } else {
                enabled = Boolean.parseBoolean(enabledString);
            }
        } else {
            enabled = false;
        }

        MinyanCreateCommand command = new MinyanCreateCommand(minyanType, locationId, nusach, notes, whatsapp, enabled, slots);

        try {
            // MinyanAdminService checks shul access, validates, saves and syncs the calendar in one transaction.
            Minyan minyan = minyanAdminService.create(organization.getId(), command);

            mv.addObject("successmessage", "You successfully created a minyan. Click <a href='/admin/" + organization.getId() + "/minyanim/'>here</a> to return to the minyan schedule. Click <a href=\"#\" onclick='branch()'>here</a> to fill in the fields like the last minyan.");

            mv.addObject("branchMinyan", minyan);

            return mv;
        } catch (IllegalArgumentException e) {
            mv.addObject("errormessage", e.getMessage());
            return mv;
        } catch (AccessDeniedException e) {
            throw e;
        } catch (Exception e) {
            log.error("Failed to create minyan for shul {}", orgId, e);

            mv.addObject("errormessage", "Sorry, there was an error saving the minyan. (M03)");
            return mv;
        }
    }

    @RequestMapping(value = "/admin/minyanim/{id}/view", method = RequestMethod.GET)
    public ModelAndView viewMinyan(@PathVariable("id") String id,
                                   @RequestParam(required = false) String success) throws Exception {
        ModelAndView mv = new ModelAndView("admin/minyanim/update");
        Minyan minyan = minyanService.findById(id);
        if (minyan == null) {
            throw new Exception("Minyan not found.");
        }
//        authenticate user has permission to edit minyan
        Organization minyanOrganization = getOrganization(minyan.getOrganizationId());
        if (minyanOrganization == null) {
            throw new Exception("Shul not found.");
        }
        mv.addObject("minyan", minyan);
        mv.addObject("organization", minyanOrganization);
        mv.addObject("locations", locationDAO.findMatching(minyanOrganization.getId()));
        if ("updated".equals(success)) {
            mv.addObject("successmessage", "The minyan was successfully updated.");
        }
        addStandardPageData(mv);
        return mv;
    }

    @AdminAction("minyan.update")
    @RequestMapping(value = "/admin/{organizationId}/minyanim/{minyanId}/update", method = RequestMethod.POST)
    public ModelAndView updateMinyan(@PathVariable("organizationId") String organizationId,
                                     @PathVariable("minyanId") String minyanId,
                                     @RequestParam(value = "type", required = false) String type,
                                     @RequestParam(value = "location", required = false) String locationId,
                                     @RequestParam(value = "sunday-time-type", required = true) String sundayTimeType,
                                     @RequestParam(value = "sunday-fixed-time", required = false) String sundayTimeString,
                                     @RequestParam(value = "sunday-zman", required = false) String sundayZman,
                                     @RequestParam(value = "sunday-zman-offset", required = false) Integer sundayZmanOffset,
                                     @RequestParam(value = "monday-time-type", required = true) String mondayTimeType,
                                     @RequestParam(value = "monday-fixed-time", required = false) String mondayTimeString,
                                     @RequestParam(value = "monday-zman", required = false) String mondayZman,
                                     @RequestParam(value = "monday-zman-offset", required = false) Integer mondayZmanOffset,
                                     @RequestParam(value = "tuesday-time-type", required = true) String tuesdayTimeType,
                                     @RequestParam(value = "tuesday-fixed-time", required = false) String tuesdayTimeString,
                                     @RequestParam(value = "tuesday-zman", required = false) String tuesdayZman,
                                     @RequestParam(value = "tuesday-zman-offset", required = false) Integer tuesdayZmanOffset,
                                     @RequestParam(value = "wednesday-time-type", required = true) String wednesdayTimeType,
                                     @RequestParam(value = "wednesday-fixed-time", required = false) String wednesdayTimeString,
                                     @RequestParam(value = "wednesday-zman", required = false) String wednesdayZman,
                                     @RequestParam(value = "wednesday-zman-offset", required = false) Integer wednesdayZmanOffset,
                                     @RequestParam(value = "thursday-time-type", required = true) String thursdayTimeType,
                                     @RequestParam(value = "thursday-fixed-time", required = false) String thursdayTimeString,
                                     @RequestParam(value = "thursday-zman", required = false) String thursdayZman,
                                     @RequestParam(value = "thursday-zman-offset", required = false) Integer thursdayZmanOffset,
                                     @RequestParam(value = "friday-time-type", required = true) String fridayTimeType,
                                     @RequestParam(value = "friday-fixed-time", required = false) String fridayTimeString,
                                     @RequestParam(value = "friday-zman", required = false) String fridayZman,
                                     @RequestParam(value = "friday-zman-offset", required = false) Integer fridayZmanOffset,
                                     @RequestParam(value = "shabbos-time-type", required = true) String shabbosTimeType,
                                     @RequestParam(value = "shabbos-fixed-time", required = false) String shabbosTimeString,
                                     @RequestParam(value = "shabbos-zman", required = false) String shabbosZman,
                                     @RequestParam(value = "shabbos-zman-offset", required = false) Integer shabbosZmanOffset,
                                     @RequestParam(value = "rc-time-type", required = true) String rcTimeType,
                                     @RequestParam(value = "rc-fixed-time", required = false) String rcTimeString,
                                     @RequestParam(value = "rc-zman", required = false) String rcZman,
                                     @RequestParam(value = "rc-zman-offset", required = false) Integer rcZmanOffset,
                                     @RequestParam(value = "yt-time-type", required = true) String ytTimeType,
                                     @RequestParam(value = "yt-fixed-time", required = false) String ytTimeString,
                                     @RequestParam(value = "yt-zman", required = false) String ytZman,
                                     @RequestParam(value = "yt-zman-offset", required = false) Integer ytZmanOffset,
                                     @RequestParam(value = "chanuka-time-type", required = true) String chanukaTimeType,
                                     @RequestParam(value = "chanuka-fixed-time", required = false) String chanukaTimeString,
                                     @RequestParam(value = "chanuka-zman", required = false) String chanukaZman,
                                     @RequestParam(value = "chanuka-zman-offset", required = false) Integer chanukaZmanOffset,
                                     @RequestParam(value = "rcc-time-type", required = true) String rccTimeType,
                                     @RequestParam(value = "rcc-fixed-time", required = false) String rccTimeString,
                                     @RequestParam(value = "rcc-zman", required = false) String rccZman,
                                     @RequestParam(value = "rcc-zman-offset", required = false) Integer rccZmanOffset,
                                     @RequestParam(value = "nusach", required = false) String nusachString,
                                     @RequestParam(value = "notes", required = false) String notes,
                                     @RequestParam(value = "whatsapp", required = false) String whatsapp,
                                     @RequestParam(value = "enabled", required = false) String enabledString) throws Exception {

//        print starting message

//        confirm user has access to organization
        Organization organization = getOrganization(organizationId);
        if (organization == null) {
            throw new Exception("Shul not found.");
        }

//        verify minyan type
        MinyanType minyanType = MinyanType.fromString(type);
        if (minyanType == null) {
            ModelAndView vm = viewMinyan(minyanId, null);
            vm.addObject("errormessage", "Sorry, there was an error creating the minyan. Please try again. (M01)");
            return vm;
        }

//        validate nusach
        Nusach nusach = Nusach.fromString(nusachString);
        if (nusach == null) {
            ModelAndView mv = viewMinyan(minyanId, null);
            mv.addObject("errormessage", "Sorry, there was an error updating the minyan. Please try again. (M02)");
            return mv;
        }

//        create minyan times (a slot that cannot be read keeps its current value)
        Map<MinyanDay, MinyanTime> slots = new EnumMap<>(MinyanDay.class);
        try {
            slots.put(MinyanDay.SUNDAY, MinyanTime.fromFormData(sundayTimeType, sundayTimeString, sundayZman, sundayZmanOffset));
            slots.put(MinyanDay.MONDAY, MinyanTime.fromFormData(mondayTimeType, mondayTimeString, mondayZman, mondayZmanOffset));
            slots.put(MinyanDay.TUESDAY, MinyanTime.fromFormData(tuesdayTimeType, tuesdayTimeString, tuesdayZman, tuesdayZmanOffset));
            slots.put(MinyanDay.WEDNESDAY, MinyanTime.fromFormData(wednesdayTimeType, wednesdayTimeString, wednesdayZman, wednesdayZmanOffset));
            slots.put(MinyanDay.THURSDAY, MinyanTime.fromFormData(thursdayTimeType, thursdayTimeString, thursdayZman, thursdayZmanOffset));
            slots.put(MinyanDay.FRIDAY, MinyanTime.fromFormData(fridayTimeType, fridayTimeString, fridayZman, fridayZmanOffset));
            slots.put(MinyanDay.SHABBOS, MinyanTime.fromFormData(shabbosTimeType, shabbosTimeString, shabbosZman, shabbosZmanOffset));
            slots.put(MinyanDay.ROSH_CHODESH, MinyanTime.fromFormData(rcTimeType, rcTimeString, rcZman, rcZmanOffset));
            slots.put(MinyanDay.YOM_TOV, MinyanTime.fromFormData(ytTimeType, ytTimeString, ytZman, ytZmanOffset));
            slots.put(MinyanDay.CHANUKA, MinyanTime.fromFormData(chanukaTimeType, chanukaTimeString, chanukaZman, chanukaZmanOffset));
            slots.put(MinyanDay.ROSH_CHODESH_CHANUKA, MinyanTime.fromFormData(rccTimeType, rccTimeString, rccZman, rccZmanOffset));
        } catch (IllegalArgumentException | NullPointerException e) {
            ModelAndView mv = viewMinyan(minyanId, null);
            mv.addObject("errormessage", "Sorry, one of the times could not be read. Please check the times and try again. (M04)");
            return mv;
        }

        // The form always sends notes and whatsapp, so an absent value means "cleared".
        MinyanUpdateCommand command = new MinyanUpdateCommand(minyanType, locationId == null ? "" : locationId, nusach,
                notes == null ? "" : notes, whatsapp == null ? "" : whatsapp, slots);

        try {
            // MinyanAdminService checks shul access, validates, saves (keeping the enabled flag), and syncs the calendar.
            minyanAdminService.update(organization.getId(), minyanId, command);
            return new ModelAndView("redirect:/admin/minyanim/" + minyanId + "/view?success=updated");
        } catch (MinyanAdminService.MinyanNotFoundException e) {
            throw new Exception("Minyan not found.");
        } catch (IllegalArgumentException e) {
            ModelAndView mv = viewMinyan(minyanId, null);
            mv.addObject("errormessage", e.getMessage());
            return mv;
        } catch (AccessDeniedException e) {
            throw e;
        } catch (Exception e) {
            log.error("Failed to update minyan {}", minyanId, e);
            ModelAndView mv = viewMinyan(minyanId, null);
            mv.addObject("errormessage", "Sorry, there was an error saving the minyan. (M03)");
            return mv;
        }
    }

    @AdminAction("minyan.delete")
    @PostMapping("/admin/{organizationId}/minyanim/{minyanId}/delete")
    public ModelAndView deleteMinyan(@PathVariable("organizationId") String organizationId, @PathVariable("minyanId") String minyanId) throws Exception {

        Organization organization = getOrganization(organizationId);
        if (organization == null) {
            throw new Exception("Shul not found.");
        }

        try {
            // MinyanAdminService checks shul access, deletes and syncs the calendar in one transaction.
            minyanAdminService.delete(organization.getId(), minyanId);
            return minyanim(organization.getId(), "The minyan was successfully deleted.", null);
        } catch (MinyanAdminService.MinyanNotFoundException e) {
            throw new AccessDeniedException("You do not have permission to delete this minyan.");
        } catch (AccessDeniedException e) {
            throw e;
        } catch (Exception e) {
            log.error("Failed to delete minyan {}", minyanId, e);
            throw new Exception("Sorry, there was an error deleting the minyan.");
        }
    }

    // ==================== Calendar Import Endpoints ====================

    /**
     * Manual trigger for calendar import for a specific organization
     */
    @AdminAction("calendar.import")
    @PostMapping("/admin/{orgId}/calendar/import")
    public ModelAndView triggerCalendarImport(@PathVariable String orgId) {
        if (!isUser()) {
            throw new AccessDeniedException("You do not have permission to access this page.");
        }

        try {
            Organization org = getOrganization(orgId);
            if (org == null) {
                ModelAndView mv = new ModelAndView("redirect:/admin/" + orgId + "/calendar-entries");
                mv.addObject("errorMessage", "Shul not found");
                return mv;
            }

            // Check if calendar URL is configured
            if (org.getCalendar() == null || org.getCalendar().trim().isEmpty()) {
                ModelAndView mv = new ModelAndView("redirect:/admin/" + orgId + "/calendar-entries");
                mv.addObject("errorMessage", "No calendar URL configured");
                return mv;
            }

            // Trigger import
            com.tbdev.teaneckminyanim.service.calendar.CalendarImportService importService = 
                    applicationContext.getBean(com.tbdev.teaneckminyanim.service.calendar.CalendarImportService.class);
            
            com.tbdev.teaneckminyanim.service.calendar.CalendarImportService.ImportResult result = 
                    importService.importCalendarForOrganization(orgId);

            ModelAndView mv = new ModelAndView("redirect:/admin/" + orgId + "/calendar-entries");
            
            if (result.success) {
                mv.addObject("successMessage",
                        "Import successful: %d new, %d updated, %d duplicates skipped".formatted(
                                result.newEntries, result.updatedEntries, result.duplicatesSkipped));
            } else {
                mv.addObject("errorMessage", "Import failed: " + result.errorMessage);
            }
            
            return mv;

        } catch (Exception e) {
            ModelAndView mv = new ModelAndView("redirect:/admin/" + orgId + "/calendar-entries");
            mv.addObject("errorMessage", "Import error: " + e.getMessage());
            return mv;
        }
    }

    /**
     * View and manage imported calendar entries for an organization
     */
    @GetMapping("/admin/{orgId}/calendar-entries")
    public ModelAndView viewCalendarEntries(
            @PathVariable String orgId,
            @RequestParam(required = false) String successMessage,
            @RequestParam(required = false) String errorMessage,
            @RequestParam(required = false) String sortBy,
            @RequestParam(required = false) String sortDir,
            @RequestParam(required = false) String filterClassification,
            @RequestParam(required = false) String filterEnabled,
            @RequestParam(required = false) String searchText,
            @RequestParam(required = false) String startDate,
            @RequestParam(required = false) String endDate,
            @RequestParam(required = false, defaultValue = "false") Boolean showNonMinyan) {
        
        if (!isUser()) {
            throw new AccessDeniedException("You do not have permission to access this page.");
        }

        ModelAndView mv = new ModelAndView("admin/calendar-entries");
        addStandardPageData(mv);

        // Default to today if no start date provided
        if (startDate == null || startDate.isEmpty()) {
            startDate = java.time.LocalDate.now().toString();
        }

        try {
            Organization org = getOrganization(orgId);
            if (org == null) {
                mv.setViewName("redirect:/admin");
                return mv;
            }

            mv.addObject("organization", org);

            // Get repository bean
            com.tbdev.teaneckminyanim.repo.OrganizationCalendarEntryRepository entryRepo =
                    applicationContext.getBean(com.tbdev.teaneckminyanim.repo.OrganizationCalendarEntryRepository.class);

            // Build sort
            org.springframework.data.domain.Sort sort = buildSort(sortBy, sortDir);

            // Get entries with filtering
            List<com.tbdev.teaneckminyanim.model.OrganizationCalendarEntry> entries = 
                    getFilteredEntries(entryRepo, orgId, filterClassification, filterEnabled, 
                                     searchText, startDate, endDate, showNonMinyan, sort);

            // Calculate statistics
            long totalEntries = entryRepo.countByOrganizationId(orgId);
            long enabledCount = entries.stream().filter(e -> e.isEnabled()).count();
            long disabledCount = entries.stream().filter(e -> !e.isEnabled()).count();
            long minyanCount = entries.stream()
                    .filter(e -> e.getClassification() != null && e.getClassification().isMinyan())
                    .count();
            long nonMinyanCount = entries.stream()
                    .filter(e -> e.getClassification() != null && e.getClassification().isNonMinyan())
                    .count();

            mv.addObject("entries", entries);
            mv.addObject("totalEntries", totalEntries);
            mv.addObject("filteredCount", entries.size());
            mv.addObject("enabledCount", enabledCount);
            mv.addObject("disabledCount", disabledCount);
            mv.addObject("minyanCount", minyanCount);
            mv.addObject("nonMinyanCount", nonMinyanCount);

            // Get locations for this organization for the dropdown
            LocationService locationService = applicationContext.getBean(LocationService.class);
            List<Location> locations = locationService.findMatching(orgId);
            mv.addObject("locations", locations);

            // Add filter/sort parameters back to view for persistence
            mv.addObject("sortBy", sortBy != null ? sortBy : "date");
            mv.addObject("sortDir", sortDir != null ? sortDir : "asc");
            mv.addObject("filterClassification", filterClassification);
            mv.addObject("filterEnabled", filterEnabled);
            mv.addObject("searchText", searchText);
            mv.addObject("startDate", startDate);
            mv.addObject("endDate", endDate);
            mv.addObject("showNonMinyan", showNonMinyan);

            if (successMessage != null) {
                mv.addObject("successMessage", successMessage);
            }
            if (errorMessage != null) {
                mv.addObject("errorMessage", errorMessage);
            }

        } catch (Exception e) {
            mv.addObject("errorMessage", "Error loading calendar entries: " + e.getMessage());
            log.error("Error loading calendar entries for org {}", orgId, e);
        }

        return mv;
    }

    /**
     * Build Sort object from request parameters
     */
    private org.springframework.data.domain.Sort buildSort(String sortBy, String sortDir) {
        String sortField = sortBy != null ? sortBy : "date";
        org.springframework.data.domain.Sort.Direction direction = 
                "desc".equalsIgnoreCase(sortDir) ?
                org.springframework.data.domain.Sort.Direction.DESC :
                org.springframework.data.domain.Sort.Direction.ASC;

        // Map sort field names to entity field names
        switch (sortField) {
            case "time":
                sortField = "startTime";
                break;
            case "title":
                sortField = "title";
                break;
            case "type":
                sortField = "classification";
                break;
            case "enabled":
                sortField = "enabled";
                break;
            case "importedAt":
                sortField = "importedAt";
                break;
            default:
                sortField = "date";
        }

        return org.springframework.data.domain.Sort.by(direction, sortField)
                .and(org.springframework.data.domain.Sort.by(org.springframework.data.domain.Sort.Direction.ASC, "startTime"));
    }

    /**
     * Get filtered entries based on request parameters
     */
    private List<com.tbdev.teaneckminyanim.model.OrganizationCalendarEntry> getFilteredEntries(
            com.tbdev.teaneckminyanim.repo.OrganizationCalendarEntryRepository entryRepo,
            String orgId,
            String filterClassification,
            String filterEnabled,
            String searchText,
            String startDate,
            String endDate,
            Boolean showNonMinyan,
            org.springframework.data.domain.Sort sort) {
        
        List<com.tbdev.teaneckminyanim.model.OrganizationCalendarEntry> entries;

        com.tbdev.teaneckminyanim.minyan.MinyanType classification = null;
        if (filterClassification != null && !filterClassification.isEmpty()) {
            try {
                classification = com.tbdev.teaneckminyanim.minyan.MinyanType.fromString(filterClassification);
            } catch (Exception e) {
                log.warn("Error parsing classification: {}", filterClassification, e);
            }
        }

        // Apply text search if provided
        if (searchText != null && !searchText.trim().isEmpty()) {
            entries = entryRepo.searchByText(orgId, searchText.trim(), sort);
        }
        // Apply full date range filter
        else if (startDate != null && !startDate.isEmpty() && endDate != null && !endDate.isEmpty()) {
            try {
                java.time.LocalDate start = java.time.LocalDate.parse(startDate);
                java.time.LocalDate end = java.time.LocalDate.parse(endDate);
                entries = entryRepo.findInRangeWithClassification(orgId, start, end, classification, sort);
            } catch (Exception e) {
                log.warn("Error parsing date range: {} to {}", startDate, endDate, e);
                entries = entryRepo.findByOrganizationId(orgId, sort);
            }
        }
        // Apply start-date-only filter (default: today onwards)
        else if (startDate != null && !startDate.isEmpty()) {
            try {
                java.time.LocalDate start = java.time.LocalDate.parse(startDate);
                entries = entryRepo.findFromDateWithClassification(orgId, start, classification, sort);
            } catch (Exception e) {
                log.warn("Error parsing start date: {}", startDate, e);
                entries = entryRepo.findByOrganizationId(orgId, sort);
            }
        }
        // Apply classification-only filter
        else if (classification != null) {
            entries = entryRepo.findByOrganizationIdAndClassification(orgId, classification, sort);
        }
        // Apply enabled filter
        else if (filterEnabled != null && !filterEnabled.isEmpty()) {
            boolean enabled = "true".equalsIgnoreCase(filterEnabled);
            entries = entryRepo.findByOrganizationIdAndEnabled(orgId, enabled, sort);
        }
        // Default: get all entries
        else {
            entries = entryRepo.findByOrganizationId(orgId, sort);
        }

        // Apply enabled filter in-memory when combined with date or classification filters
        if (filterEnabled != null && !filterEnabled.isEmpty()
                && (startDate != null && !startDate.isEmpty() || classification != null)) {
            boolean enabled = "true".equalsIgnoreCase(filterEnabled);
            entries = entries.stream()
                    .filter(e -> e.isEnabled() == enabled)
                    .collect(java.util.stream.Collectors.toList());
        }

        // Filter out non-minyan entries by default unless showNonMinyan is true
        if (!showNonMinyan) {
            entries = entries.stream()
                    .filter(e -> e.getClassification() == null ||
                                !e.getClassification().isNonMinyan())
                    .collect(java.util.stream.Collectors.toList());
        }

        return entries;
    }

    /**
     * Toggle enabled/disabled status for a calendar entry
     */
    @AdminAction("calendar-entry.toggle")
    @PostMapping("/admin/{orgId}/calendar-entries/{entryId}/toggle")
    public Object toggleCalendarEntry(@PathVariable String orgId,
                                      @PathVariable Long entryId,
                                      @RequestParam(required = false) String returnTo,
                                      @RequestHeader(value = "Referer", required = false) String referer,
                                      @RequestHeader(value = "X-Requested-With", required = false) String requestedWith,
                                      @RequestHeader(value = "Accept", required = false) String acceptHeader) {
        boolean ajaxRequest = "XMLHttpRequest".equalsIgnoreCase(requestedWith)
                || (acceptHeader != null && acceptHeader.contains("application/json"));

        if (!isUser()) {
            if (ajaxRequest) {
                return ResponseEntity.status(HttpStatus.FORBIDDEN)
                        .body(Map.of("success", false, "message", "You do not have permission to perform this action."));
            }
            throw new AccessDeniedException("You do not have permission to perform this action.");
        }

        try {
            Organization org = getOrganization(orgId);
            if (org == null) {
                String message = "Shul not found";
                if (ajaxRequest) {
                    return ResponseEntity.status(HttpStatus.NOT_FOUND)
                            .body(Map.of("success", false, "message", message));
                }
                return buildCalendarEntriesRedirect(orgId, resolveReturnTo(returnTo, referer), "errorMessage", message);
            }

            com.tbdev.teaneckminyanim.repo.OrganizationCalendarEntryRepository entryRepo = 
                    applicationContext.getBean(com.tbdev.teaneckminyanim.repo.OrganizationCalendarEntryRepository.class);

            Optional<com.tbdev.teaneckminyanim.model.OrganizationCalendarEntry> entryOpt = 
                    entryRepo.findById(entryId);

            if (entryOpt.isPresent()) {
                com.tbdev.teaneckminyanim.model.OrganizationCalendarEntry entry = entryOpt.get();
                
                // Verify entry belongs to this organization
                if (!entry.getOrganizationId().equals(orgId)) {
                    throw new AccessDeniedException("Entry does not belong to this shul");
                }

                // Toggle enabled status
                boolean enablingEntry = !entry.isEnabled();
                entry.setEnabled(enablingEntry);
                entry.setEnabledManuallySet(true);
                if (enablingEntry && entry.isSourceDeleted()) {
                    entry.setDuplicateReason(OrganizationCalendarEntry.SOURCE_RESTORED_REASON);
                }
                entryRepo.save(entry);
                calendarMaterializationService.syncImportedEntryLive(entry);

                String message = "Entry " + (entry.isEnabled() ? "enabled" : "disabled");
                if (ajaxRequest) {
                    Map<String, Object> body = new LinkedHashMap<>();
                    body.put("success", true);
                    body.put("message", message);
                    body.put("entryId", entry.getId());
                    body.put("enabled", entry.isEnabled());
                    return ResponseEntity.ok(body);
                }
                return buildCalendarEntriesRedirect(orgId, resolveReturnTo(returnTo, referer), "successMessage", message);
            } else {
                String message = "Entry not found";
                if (ajaxRequest) {
                    return ResponseEntity.status(HttpStatus.NOT_FOUND)
                            .body(Map.of("success", false, "message", message));
                }
                return buildCalendarEntriesRedirect(orgId, resolveReturnTo(returnTo, referer), "errorMessage", message);
            }

        } catch (Exception e) {
            String message = (e.getMessage() != null && !e.getMessage().isBlank())
                    ? e.getMessage()
                    : "Entry update failed";
            if (ajaxRequest) {
                return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                        .body(Map.of("success", false, "message", message));
            }
            return buildCalendarEntriesRedirect(orgId, resolveReturnTo(returnTo, referer), "errorMessage", message);
        }
    }

    /**
     * Update location for a calendar entry
     */
    @AdminAction("calendar-entry.update-location")
    @PostMapping("/admin/{orgId}/calendar-entries/{entryId}/update-location")
    public Object updateEntryLocation(@PathVariable String orgId,
                                      @PathVariable Long entryId,
                                      @RequestParam(required = false) String locationId,
                                      @RequestParam(required = false) String returnTo,
                                      @RequestHeader(value = "Referer", required = false) String referer,
                                      @RequestHeader(value = "X-Requested-With", required = false) String requestedWith,
                                      @RequestHeader(value = "Accept", required = false) String acceptHeader) {
        boolean ajaxRequest = "XMLHttpRequest".equalsIgnoreCase(requestedWith)
                || (acceptHeader != null && acceptHeader.contains("application/json"));

        if (!isUser()) {
            if (ajaxRequest) {
                return ResponseEntity.status(HttpStatus.FORBIDDEN)
                        .body(Map.of("success", false, "message", "You do not have permission to perform this action."));
            }
            throw new AccessDeniedException("You do not have permission to perform this action.");
        }

        try {
            Organization org = getOrganization(orgId);
            if (org == null) {
                String message = "Shul not found";
                if (ajaxRequest) {
                    return ResponseEntity.status(HttpStatus.NOT_FOUND)
                            .body(Map.of("success", false, "message", message));
                }
                return buildCalendarEntriesRedirect(orgId, resolveReturnTo(returnTo, referer), "errorMessage", message);
            }

            com.tbdev.teaneckminyanim.repo.OrganizationCalendarEntryRepository entryRepo = 
                    applicationContext.getBean(com.tbdev.teaneckminyanim.repo.OrganizationCalendarEntryRepository.class);

            Optional<com.tbdev.teaneckminyanim.model.OrganizationCalendarEntry> entryOpt = 
                    entryRepo.findById(entryId);

            if (entryOpt.isEmpty()) {
                String message = "Entry not found";
                if (ajaxRequest) {
                    return ResponseEntity.status(HttpStatus.NOT_FOUND)
                            .body(Map.of("success", false, "message", message));
                }
                return buildCalendarEntriesRedirect(orgId, resolveReturnTo(returnTo, referer), "errorMessage", message);
            }
            com.tbdev.teaneckminyanim.model.OrganizationCalendarEntry entry = entryOpt.get();

            // Verify entry belongs to this organization
            if (!entry.getOrganizationId().equals(orgId)) {
                throw new AccessDeniedException("Entry does not belong to this shul");
            }

            String successMessage;
            if (locationId != null && !locationId.isEmpty()) {
                LocationService locationService = applicationContext.getBean(LocationService.class);
                Location location = locationService.findById(locationId);
                if (location == null || !orgId.equals(location.getOrganizationId())) {
                    String message = "Location not found";
                    if (ajaxRequest) {
                        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                                .body(Map.of("success", false, "message", message));
                    }
                    return buildCalendarEntriesRedirect(orgId, resolveReturnTo(returnTo, referer), "errorMessage", message);
                }
                entry.setLocation(location.getName());
                successMessage = "Location updated";
            } else {
                entry.setLocation(null);
                successMessage = "Location cleared";
            }

            entry.setLocationManuallyEdited(true);
            entry.setManuallyEditedBy(getCurrentUser().getUsername());
            entry.setManuallyEditedAt(java.time.LocalDateTime.now());
            entryRepo.save(entry);
            calendarMaterializationService.syncImportedEntryLive(entry);

            if (ajaxRequest) {
                Map<String, Object> body = new LinkedHashMap<>();
                body.put("success", true);
                body.put("message", successMessage);
                body.put("entryId", entry.getId());
                body.put("locationName", entry.getLocation());
                body.put("locationManuallyEdited", entry.isLocationManuallyEdited());
                return ResponseEntity.ok(body);
            }
            return buildCalendarEntriesRedirect(orgId, resolveReturnTo(returnTo, referer), "successMessage", successMessage);

        } catch (Exception e) {
            String message = (e.getMessage() != null && !e.getMessage().isBlank())
                    ? e.getMessage()
                    : "Location update failed";
            log.error("Error updating location for entry {}: {}", entryId, message, e);
            if (ajaxRequest) {
                return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                        .body(Map.of("success", false, "message", message));
            }
            return buildCalendarEntriesRedirect(orgId, resolveReturnTo(returnTo, referer), "errorMessage", message);
        }
    }

    /**
     * Reimport all calendar entries for an organization (override all existing data)
     */
    @AdminAction("calendar.reimport-all")
    @PostMapping("/admin/{orgId}/calendar/reimport-all")
    public RedirectView reimportAllCalendarEntries(@PathVariable String orgId) {
        if (!isUser()) {
            throw new AccessDeniedException("You do not have permission to perform this action.");
        }

        try {
            Organization org = getOrganization(orgId);
            if (org == null) {
                return new RedirectView("/admin/" + orgId + "/calendar-entries?errorMessage=Shul+not+found");
            }

            // Delete all existing entries for this organization
            com.tbdev.teaneckminyanim.repo.OrganizationCalendarEntryRepository entryRepo = 
                    applicationContext.getBean(com.tbdev.teaneckminyanim.repo.OrganizationCalendarEntryRepository.class);
            
            List<com.tbdev.teaneckminyanim.model.OrganizationCalendarEntry> existingEntries = 
                    entryRepo.findByOrganizationIdOrderByDateDesc(orgId);
            
            entryRepo.deleteAll(existingEntries);
            long deletedMaterialized = calendarMaterializationService.clearImportedEventsForOrganization(orgId);
            log.info("Deleted {} existing entries and {} imported materialized rows for organization {}",
                    existingEntries.size(), deletedMaterialized, orgId);

            // Trigger fresh import
            com.tbdev.teaneckminyanim.service.calendar.CalendarImportService importService = 
                    applicationContext.getBean(com.tbdev.teaneckminyanim.service.calendar.CalendarImportService.class);
            
            com.tbdev.teaneckminyanim.service.calendar.CalendarImportService.ImportResult result = 
                    importService.importCalendarForOrganization(orgId);

            if (result.success) {
                return new RedirectView("/admin/" + orgId + "/calendar-entries?successMessage=Reimport+complete:+" 
                        + result.newEntries + "+entries+imported");
            } else {
                return new RedirectView("/admin/" + orgId + "/calendar-entries?errorMessage=Reimport+failed:+" 
                        + result.errorMessage);
            }

        } catch (Exception e) {
            log.error("Error reimporting calendar for organization {}: {}", orgId, e.getMessage(), e);
            return new RedirectView("/admin/" + orgId + "/calendar-entries?errorMessage=Reimport+failed:+" + e.getMessage());
        }
    }

    @Autowired
    private org.springframework.context.ApplicationContext applicationContext;

    private RedirectView buildCalendarEntriesRedirect(
            String orgId,
            String returnTo,
            String messageParam,
            String message) {
        String basePath = "/admin/" + orgId + "/calendar-entries";
        String target = (returnTo != null && returnTo.startsWith(basePath)) ? returnTo : basePath;
        String separator = target.contains("?") ? "&" : "?";
        String encodedMessage = URLEncoder.encode(message != null ? message : "", StandardCharsets.UTF_8);
        return new RedirectView(target + separator + messageParam + "=" + encodedMessage);
    }

    private String resolveReturnTo(String returnTo, String referer) {
        if (returnTo != null && !returnTo.isBlank()) {
            return returnTo;
        }
        if (referer == null || referer.isBlank()) {
            return null;
        }
        try {
            URI uri = URI.create(referer);
            String path = uri.getPath();
            if (path == null || path.isBlank()) {
                return null;
            }
            if (uri.getQuery() != null && !uri.getQuery().isBlank()) {
                return path + "?" + uri.getQuery();
            }
            return path;
        } catch (Exception ignored) {
            return null;
        }
    }
}
