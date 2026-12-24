package com.tbdev.teaneckminyanim.api.admin;

import com.jayway.jsonpath.JsonPath;
import com.tbdev.teaneckminyanim.enums.ApiScope;
import com.tbdev.teaneckminyanim.enums.Nusach;
import com.tbdev.teaneckminyanim.enums.Role;
import com.tbdev.teaneckminyanim.minyan.MinyanType;
import com.tbdev.teaneckminyanim.model.Location;
import com.tbdev.teaneckminyanim.model.Organization;
import com.tbdev.teaneckminyanim.model.OrganizationCalendarEntry;
import com.tbdev.teaneckminyanim.model.TNMUser;
import com.tbdev.teaneckminyanim.repo.ApiKeyRepository;
import com.tbdev.teaneckminyanim.repo.AppSessionRepository;
import com.tbdev.teaneckminyanim.repo.CalendarEventRepository;
import com.tbdev.teaneckminyanim.repo.LocationRepository;
import com.tbdev.teaneckminyanim.repo.MinyanRepository;
import com.tbdev.teaneckminyanim.repo.OrganizationCalendarEntryRepository;
import com.tbdev.teaneckminyanim.repo.OrganizationRepository;
import com.tbdev.teaneckminyanim.repo.TNMUserRepository;
import com.tbdev.teaneckminyanim.service.CalendarMaterializationService;
import com.tbdev.teaneckminyanim.service.auth.ApiKeyService;
import com.tbdev.teaneckminyanim.service.calendar.CalendarImportService;
import com.tbdev.teaneckminyanim.service.recaptcha.RecaptchaService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The calendar admin API through the real application stack on H2, with the remote import mocked. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:calendar-admin-api;MODE=MariaDB;DB_CLOSE_DELAY=-1",
        "spring.datasource.driverClassName=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect",
        "logging.level.org.springframework.web=INFO",
        "superadmin.email="
})
@AutoConfigureMockMvc
class CalendarAdminApiIntegrationTest {
    private static final String BASE = "/api/v1/organizations/ORGA";

    @Autowired private MockMvc mvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private TNMUserRepository userRepository;
    @Autowired private OrganizationRepository organizations;
    @Autowired private LocationRepository locations;
    @Autowired private MinyanRepository minyanim;
    @Autowired private CalendarEventRepository calendarEvents;
    @Autowired private OrganizationCalendarEntryRepository entries;
    @Autowired private ApiKeyRepository apiKeyRepository;
    @Autowired private AppSessionRepository appSessions;
    @Autowired private ApiKeyService apiKeys;
    @Autowired private CalendarMaterializationService materialization;

    @MockitoBean private RecaptchaService recaptchaService;
    @MockitoBean private CalendarImportService importService;

    private int ipCounter;
    private String managerKey;
    private String superKey;
    private String userKey;
    private String readOnlyKey;
    private Long entryId;
    private Long otherShulEntryId;
    private final LocalDate today = LocalDate.now();

    @BeforeEach
    void seed() {
        jdbc.update("DELETE FROM SPRING_SESSION");
        jdbc.update("DELETE FROM AUTH_AUDIT_EVENT");
        apiKeyRepository.deleteAll();
        appSessions.deleteAll();
        calendarEvents.deleteAll();
        entries.deleteAll();
        minyanim.deleteAll();
        locations.deleteAll();
        userRepository.deleteAll();
        organizations.deleteAll();

        Organization a = shul("ORGA", "Shul A", "shul-a");
        a.setCalendar("https://example.com/a.csv");
        organizations.save(a);
        Organization nocal = shul("ORGB", "Shul B", "shul-b");
        organizations.save(nocal);
        locations.save(new Location("LOC-A1", "Main Sanctuary", "ORGA"));
        locations.save(new Location("LOC-A2", "Beis Medrash", "ORGA"));
        locations.save(new Location("LOC-B1", "Other Hall", "ORGB"));
        userRepository.save(account("SUPER1", "superadmin", null, Role.ADMIN));
        userRepository.save(account("MGR1", "manager", "ORGA", Role.ADMIN));
        userRepository.save(account("USR1", "plainuser", "ORGA", Role.USER));

        entryId = entries.save(entry("ORGA", "fp-a", "Mincha", LocalTime.of(18, 0))).getId();
        otherShulEntryId = entries.save(entry("ORGB", "fp-b", "Mincha", LocalTime.of(18, 5))).getId();
        materialization.syncImportedEntriesInRangeLive("ORGA", today, today);

        Set<ApiScope> all = Set.of(ApiScope.SCHEDULE_READ, ApiScope.CALENDAR_WRITE);
        managerKey = createKey("manager", all);
        superKey = createKey("superadmin", all);
        userKey = createKey("plainuser", all);
        readOnlyKey = createKey("manager", Set.of(ApiScope.SCHEDULE_READ));
    }

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    // --- list ------------------------------------------------------------------------------------------------

    @Test
    void listReturnsEntriesIncludingDisabledOnes() throws Exception {
        OrganizationCalendarEntry disabled = entry("ORGA", "fp-a2", "Maariv", LocalTime.of(19, 0));
        disabled.setEnabled(false);
        entries.save(disabled);

        mvc.perform(api(get(BASE + "/calendar-entries")).header("Authorization", bearer(readOnlyKey))
                        .param("start", today.toString()).param("end", today.plusDays(1).toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.meta.count").value(2))
                .andExpect(jsonPath("$.meta.start").value(today.toString()))
                .andExpect(jsonPath("$.data[0].title").value("Mincha"))
                .andExpect(jsonPath("$.data[0].startTime").value("18:00"))
                .andExpect(jsonPath("$.data[0].classification").value("MINCHA"))
                .andExpect(jsonPath("$.data[0].enabled").value(true))
                .andExpect(jsonPath("$.data[0].enabledManuallySet").value(false))
                .andExpect(jsonPath("$.data[0].locationManuallyEdited").value(false))
                .andExpect(jsonPath("$.data[0].sourceDeleted").value(false))
                .andExpect(jsonPath("$.data[1].enabled").value(false));
    }

    @Test
    void listValidatesRange() throws Exception {
        mvc.perform(api(get(BASE + "/calendar-entries")).header("Authorization", bearer(managerKey)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"));
        mvc.perform(api(get(BASE + "/calendar-entries")).header("Authorization", bearer(managerKey))
                        .param("start", today.toString()).param("end", today.plusDays(90).toString()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"));
    }

    // --- PATCH entry -----------------------------------------------------------------------------------------

    @Test
    void disablingAnEntryRemovesItFromThePublicScheduleAndEnablingRestoresIt() throws Exception {
        assertThat(publicEventCount()).isEqualTo(1);

        mvc.perform(patchEntry(managerKey, entryId, "{\"enabled\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(String.valueOf(entryId)))
                .andExpect(jsonPath("$.data.enabled").value(false))
                .andExpect(jsonPath("$.data.enabledManuallySet").value(true));
        assertThat(publicEventCount()).isZero();

        mvc.perform(patchEntry(managerKey, entryId, "{\"enabled\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.enabled").value(true));
        assertThat(publicEventCount()).isEqualTo(1);
    }

    @Test
    void locationPatchChangesThePublicScheduleAndClears() throws Exception {
        mvc.perform(patchEntry(managerKey, entryId, "{\"locationId\":\"LOC-A2\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.location").value("Beis Medrash"))
                .andExpect(jsonPath("$.data.locationManuallyEdited").value(true))
                .andExpect(jsonPath("$.data.editedBy").value("manager"));
        assertThat(publicLocationNames()).containsExactly("Beis Medrash");

        mvc.perform(patchEntry(managerKey, entryId, "{\"locationId\":\"\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.location").doesNotExist());
        assertThat(publicLocationNames()).doesNotContain("Beis Medrash");
    }

    @Test
    void patchRejectsBadInput() throws Exception {
        mvc.perform(patchEntry(managerKey, entryId, "{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"));
        mvc.perform(patchEntry(managerKey, entryId, "{\"enable\":false}"))
                .andExpect(status().isBadRequest());
        mvc.perform(patchEntry(managerKey, entryId, "{\"enabled\":\"maybe\"}"))
                .andExpect(status().isBadRequest());
        // A location of another shul is rejected and changes nothing, even with a valid enabled in the same body.
        mvc.perform(patchEntry(managerKey, entryId, "{\"enabled\":false,\"locationId\":\"LOC-B1\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.message").value("Location not found"));
        assertThat(entries.findById(entryId).orElseThrow().isEnabled()).isTrue();
    }

    @Test
    void patchOfMissingOrForeignEntryIs404() throws Exception {
        mvc.perform(patchEntry(managerKey, otherShulEntryId, "{\"enabled\":false}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
        mvc.perform(patchEntry(managerKey, 999999L, "{\"enabled\":false}")).andExpect(status().isNotFound());
        mvc.perform(api(patch(BASE + "/calendar-entries/abc")).header("Authorization", bearer(managerKey))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":false}"))
                .andExpect(status().isNotFound());
        assertThat(entries.findById(otherShulEntryId).orElseThrow().isEnabled()).isTrue();
    }

    // --- import / reimport -----------------------------------------------------------------------------------

    @Test
    void importReturnsCounts() throws Exception {
        when(importService.importCalendarForOrganization("ORGA")).thenReturn(importSuccess());

        mvc.perform(api(post(BASE + "/calendar/import")).header("Authorization", bearer(managerKey)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalParsed").value(10))
                .andExpect(jsonPath("$.data.newEntries").value(4))
                .andExpect(jsonPath("$.data.updatedEntries").value(5))
                .andExpect(jsonPath("$.data.duplicatesSkipped").value(1))
                .andExpect(jsonPath("$.data.disabledMissingEntries").value(2));
    }

    @Test
    void importFailureIsACleanBadGateway() throws Exception {
        CalendarImportService.ImportResult failed = new CalendarImportService.ImportResult();
        failed.success = false;
        failed.errorMessage = "Calendar returned HTTP 500";
        when(importService.importCalendarForOrganization("ORGA")).thenReturn(failed);

        mvc.perform(api(post(BASE + "/calendar/import")).header("Authorization", bearer(managerKey)))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.error.code").value("IMPORT_FAILED"))
                .andExpect(jsonPath("$.error.message").value("Calendar import failed: Calendar returned HTTP 500"));
    }

    @Test
    void importWithoutCalendarUrlIsAValidationError() throws Exception {
        userRepository.save(account("MGR2", "manager-b", "ORGB", Role.ADMIN));
        String keyB = createKey("manager-b", Set.of(ApiScope.CALENDAR_WRITE));

        mvc.perform(api(post("/api/v1/organizations/ORGB/calendar/import")).header("Authorization", bearer(keyB)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.message").value("This shul has no calendar URL configured"));
        verify(importService, never()).importCalendarForOrganization(anyString());
    }

    @Test
    void plainUserCannotImport() throws Exception {
        mvc.perform(api(post(BASE + "/calendar/import")).header("Authorization", bearer(userKey)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("FORBIDDEN"));
        mvc.perform(api(post(BASE + "/calendar/reimport-all")).header("Authorization", bearer(userKey)))
                .andExpect(status().isForbidden());
        verify(importService, never()).importCalendarForOrganization(anyString());
        assertThat(entries.count()).isEqualTo(2);
    }

    @Test
    void reimportDeletesEntriesAndImportedEventsThenImports() throws Exception {
        when(importService.importCalendarForOrganization("ORGA")).thenReturn(importSuccess());
        assertThat(publicEventCount()).isEqualTo(1);

        mvc.perform(api(post(BASE + "/calendar/reimport-all")).header("Authorization", bearer(managerKey)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.deletedEntries").value(1))
                .andExpect(jsonPath("$.data.deletedMaterializedEvents").value(1))
                .andExpect(jsonPath("$.data.newEntries").value(4));

        assertThat(entries.findByOrganizationIdOrderByDateDesc("ORGA")).isEmpty();
        assertThat(entries.findByOrganizationIdOrderByDateDesc("ORGB")).hasSize(1);
        assertThat(publicEventCount()).isZero();
    }

    // --- rematerialize ---------------------------------------------------------------------------------------

    @Test
    void rematerializeRebuildsTheShulsCalendar() throws Exception {
        mvc.perform(api(post(BASE + "/calendar/rematerialize")).header("Authorization", bearer(managerKey)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.organizationId").value("ORGA"))
                .andExpect(jsonPath("$.data.windowStart").exists())
                .andExpect(jsonPath("$.data.windowEnd").exists());
        assertThat(publicEventCount()).isEqualTo(1);
    }

    @Test
    void rematerializeAllIsSuperAdminOnly() throws Exception {
        mvc.perform(api(post("/api/v1/calendar/rematerialize-all")).header("Authorization", bearer(superKey)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.windowStart").exists())
                .andExpect(jsonPath("$.data.organizationId").doesNotExist());
        mvc.perform(api(post("/api/v1/calendar/rematerialize-all")).header("Authorization", bearer(managerKey)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("FORBIDDEN"));
    }

    // --- authorization matrix --------------------------------------------------------------------------------

    @Test
    void withoutATokenEveryEndpointIs401() throws Exception {
        mvc.perform(api(get(BASE + "/calendar-entries")).param("start", today.toString()).param("end", today.toString()))
                .andExpect(status().isUnauthorized());
        mvc.perform(api(patch(BASE + "/calendar-entries/" + entryId)).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(api(post(BASE + "/calendar/import"))).andExpect(status().isUnauthorized());
        mvc.perform(api(post(BASE + "/calendar/reimport-all"))).andExpect(status().isUnauthorized());
        mvc.perform(api(post(BASE + "/calendar/rematerialize"))).andExpect(status().isUnauthorized());
        mvc.perform(api(post("/api/v1/calendar/rematerialize-all"))).andExpect(status().isUnauthorized());
    }

    @Test
    void aKeyWithoutCalendarWriteScopeIs403() throws Exception {
        mvc.perform(patchEntry(readOnlyKey, entryId, "{\"enabled\":false}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("INSUFFICIENT_SCOPE"));
        mvc.perform(api(post(BASE + "/calendar/import")).header("Authorization", bearer(readOnlyKey)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("INSUFFICIENT_SCOPE"));
        mvc.perform(api(post(BASE + "/calendar/rematerialize")).header("Authorization", bearer(readOnlyKey)))
                .andExpect(status().isForbidden());
        mvc.perform(api(post("/api/v1/calendar/rematerialize-all")).header("Authorization", bearer(readOnlyKey)))
                .andExpect(status().isForbidden());
    }

    @Test
    void anotherShulIs403AndUnknownShulIs404() throws Exception {
        mvc.perform(api(post("/api/v1/organizations/ORGB/calendar/rematerialize")).header("Authorization", bearer(managerKey)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("FORBIDDEN"));
        mvc.perform(api(get("/api/v1/organizations/ORGB/calendar-entries")).header("Authorization", bearer(managerKey))
                        .param("start", today.toString()).param("end", today.toString()))
                .andExpect(status().isForbidden());
        mvc.perform(api(post("/api/v1/organizations/nope/calendar/import")).header("Authorization", bearer(managerKey)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
        mvc.perform(api(get("/api/v1/organizations/nope/calendar-entries")).header("Authorization", bearer(managerKey))
                        .param("start", today.toString()).param("end", today.toString()))
                .andExpect(status().isNotFound());
    }

    // --- helpers ---------------------------------------------------------------------------------------------

    private List<Object> publicEvents() throws Exception {
        String json = mvc.perform(api(get("/api/v1/organizations/ORGA/schedule")).param("date", today.toString()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(json, "$.data");
    }

    private int publicEventCount() throws Exception {
        return publicEvents().size();
    }

    private List<String> publicLocationNames() throws Exception {
        String json = mvc.perform(api(get("/api/v1/organizations/ORGA/schedule")).param("date", today.toString()))
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(json, "$.data[*].locationName");
    }

    private MockHttpServletRequestBuilder patchEntry(String key, Long id, String body) {
        return api(patch(BASE + "/calendar-entries/" + id)).header("Authorization", bearer(key))
                .contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static CalendarImportService.ImportResult importSuccess() {
        CalendarImportService.ImportResult result = new CalendarImportService.ImportResult();
        result.success = true;
        result.totalParsed = 10;
        result.newEntries = 4;
        result.updatedEntries = 5;
        result.duplicatesSkipped = 1;
        result.disabledMissingEntries = 2;
        return result;
    }

    private OrganizationCalendarEntry entry(String orgId, String fingerprint, String title, LocalTime time) {
        return OrganizationCalendarEntry.builder()
                .organizationId(orgId)
                .date(today)
                .startTime(time)
                .title(title)
                .fingerprint(fingerprint)
                .classification(MinyanType.MINCHA)
                .enabled(true)
                .build();
    }

    private static String bearer(String key) {
        return "Bearer " + key;
    }

    private MockHttpServletRequestBuilder api(MockHttpServletRequestBuilder builder) {
        // A fresh client IP per request keeps these tests clear of the rate limits.
        return builder.with(remote("10.9." + (ipCounter / 250) + "." + (ipCounter++ % 250 + 1)));
    }

    private static RequestPostProcessor remote(String ip) {
        return request -> {
            request.setRemoteAddr(ip);
            return request;
        };
    }

    private String createKey(String owner, Set<ApiScope> scopes) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                "superadmin", null, List.of(new SimpleGrantedAuthority(Role.ADMIN.getName()))));
        try {
            String accountId = userRepository.findAll().stream()
                    .filter(u -> owner.equals(u.getUsername())).findFirst().orElseThrow().getId();
            return apiKeys.create(accountId, "test key", false, scopes, Set.of()).rawKey();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private static Organization shul(String id, String name, String slug) {
        Organization organization = new Organization();
        organization.setId(id);
        organization.setName(name);
        organization.setUrlSlug(slug);
        organization.setEnabled(true);
        organization.setOrgColor("#275ed8");
        organization.setNusach(Nusach.ASHKENAZ);
        return organization;
    }

    private static TNMUser account(String id, String username, String organizationId, Role role) {
        return TNMUser.builder()
                .id(id)
                .username(username)
                .email(username + "@example.com")
                .encryptedPassword(new BCryptPasswordEncoder().encode("correct-horse-battery"))
                .organizationId(organizationId)
                .roleId(role.getId())
                .enabled(true)
                .build();
    }
}
