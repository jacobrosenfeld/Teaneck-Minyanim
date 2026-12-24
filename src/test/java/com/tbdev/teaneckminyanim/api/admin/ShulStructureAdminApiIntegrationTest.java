package com.tbdev.teaneckminyanim.api.admin;

import com.jayway.jsonpath.JsonPath;
import com.tbdev.teaneckminyanim.enums.ApiScope;
import com.tbdev.teaneckminyanim.enums.Nusach;
import com.tbdev.teaneckminyanim.enums.Role;
import com.tbdev.teaneckminyanim.minyan.MinyanType;
import com.tbdev.teaneckminyanim.model.Location;
import com.tbdev.teaneckminyanim.model.Minyan;
import com.tbdev.teaneckminyanim.model.Organization;
import com.tbdev.teaneckminyanim.model.TNMUser;
import com.tbdev.teaneckminyanim.repo.ApiKeyRepository;
import com.tbdev.teaneckminyanim.repo.AppSessionRepository;
import com.tbdev.teaneckminyanim.repo.CalendarEventRepository;
import com.tbdev.teaneckminyanim.repo.LocationRepository;
import com.tbdev.teaneckminyanim.repo.MinyanRepository;
import com.tbdev.teaneckminyanim.repo.OrganizationRepository;
import com.tbdev.teaneckminyanim.repo.TNMUserRepository;
import com.tbdev.teaneckminyanim.service.CalendarMaterializationService;
import com.tbdev.teaneckminyanim.service.auth.ApiKeyService;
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
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The locations API and minyan create/delete through the real application stack on H2. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:shul-structure-admin-api;MODE=MariaDB;DB_CLOSE_DELAY=-1",
        "spring.datasource.driverClassName=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect",
        "logging.level.org.springframework.web=INFO",
        "superadmin.email="
})
@AutoConfigureMockMvc
class ShulStructureAdminApiIntegrationTest {
    private static final String BASE = "/api/v1/organizations/ORGA";
    private static final String NEW_TIME = "21:37";

    @Autowired private MockMvc mvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private TNMUserRepository userRepository;
    @Autowired private OrganizationRepository organizations;
    @Autowired private LocationRepository locations;
    @Autowired private MinyanRepository minyanim;
    @Autowired private CalendarEventRepository calendarEvents;
    @Autowired private ApiKeyRepository apiKeyRepository;
    @Autowired private AppSessionRepository appSessions;
    @Autowired private ApiKeyService apiKeys;
    @Autowired private CalendarMaterializationService materialization;

    @MockitoBean private RecaptchaService recaptchaService;

    private int ipCounter;
    private String managerKey;

    @BeforeEach
    void seed() {
        jdbc.update("DELETE FROM SPRING_SESSION");
        jdbc.update("DELETE FROM AUTH_AUDIT_EVENT");
        apiKeyRepository.deleteAll();
        appSessions.deleteAll();
        calendarEvents.deleteAll();
        minyanim.deleteAll();
        locations.deleteAll();
        userRepository.deleteAll();
        organizations.deleteAll();

        organizations.save(shul("ORGA", "Shul A", "shul-a"));
        organizations.save(shul("ORGB", "Shul B", "shul-b"));
        locations.save(new Location("LOC-A1", "Main Sanctuary", "ORGA"));
        locations.save(new Location("LOC-A2", "Beis Medrash", "ORGA"));
        locations.save(new Location("LOC-B1", "Other Hall", "ORGB"));
        minyanim.save(minyan("MIN-A1", "ORGA", "LOC-A1", "T7:0:0:0"));
        minyanim.save(minyan("MIN-B1", "ORGB", "LOC-B1", "T7:0:0:0"));
        userRepository.save(account("SUPER1", "superadmin", null));
        userRepository.save(account("MGR1", "manager", "ORGA"));
        userRepository.save(account("MGR2", "manager-b", "ORGB"));

        materialization.syncRulesForOrganizationLive("ORGA");
        managerKey = createKey("manager", Set.of(ApiScope.SCHEDULE_READ, ApiScope.MINYANIM_WRITE, ApiScope.SHUL_WRITE), Set.of());
    }

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    // --- locations --------------------------------------------------------------------------------------

    @Test
    void locationCrudRoundTrip() throws Exception {
        mvc.perform(api(get(BASE + "/locations")).header("Authorization", bearer(managerKey)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.meta.count").value(2))
                .andExpect(jsonPath("$.data[?(@.id=='LOC-A1')].minyanCount").value(1))
                .andExpect(jsonPath("$.data[?(@.id=='LOC-A2')].minyanCount").value(0));

        String created = mvc.perform(json(post(BASE + "/locations"), managerKey, "{\"name\":\"  Social Hall \"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.name").value("Social Hall"))
                .andExpect(jsonPath("$.data.minyanCount").value(0))
                .andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(created, "$.data.id");
        assertThat(locations.findById(id).orElseThrow().getOrganizationId()).isEqualTo("ORGA");

        mvc.perform(json(patch(BASE + "/locations/" + id), managerKey, "{\"name\":\"Lobby\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("Lobby"));
        assertThat(locations.findById(id).orElseThrow().getName()).isEqualTo("Lobby");

        mvc.perform(api(delete(BASE + "/locations/" + id)).header("Authorization", bearer(managerKey)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.deleted").value(true))
                .andExpect(jsonPath("$.data.id").value(id));
        assertThat(locations.findById(id)).isEmpty();
    }

    @Test
    void locationValidation() throws Exception {
        mvc.perform(json(post(BASE + "/locations"), managerKey, "{\"name\":\"  \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"));
        mvc.perform(json(post(BASE + "/locations"), managerKey, "{}"))
                .andExpect(status().isBadRequest());
        mvc.perform(json(post(BASE + "/locations"), managerKey, "{\"name\":\"main SANCTUARY\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"));
        mvc.perform(json(post(BASE + "/locations"), managerKey, "{\"nam\":\"typo\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(json(patch(BASE + "/locations/LOC-A2"), managerKey, "{\"name\":\"Main Sanctuary\"}"))
                .andExpect(status().isBadRequest());
        assertThat(locations.findByOrganizationId("ORGA")).hasSize(2);
    }

    @Test
    void renameShowsUpInPublicSchedule() throws Exception {
        assertThat(publicLocationNames()).containsOnly("Main Sanctuary");

        mvc.perform(json(patch(BASE + "/locations/LOC-A1"), managerKey, "{\"name\":\"Grand Sanctuary\"}"))
                .andExpect(status().isOk());

        assertThat(publicLocationNames()).isNotEmpty().containsOnly("Grand Sanctuary");
    }

    @Test
    void deletingALocationInUseIsAConflictListingTheMinyanim() throws Exception {
        mvc.perform(api(delete(BASE + "/locations/LOC-A1")).header("Authorization", bearer(managerKey)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("LOCATION_IN_USE"))
                .andExpect(jsonPath("$.error.message").value("This location is used by 1 minyan. Move or delete them first."))
                .andExpect(jsonPath("$.meta.minyanim.length()").value(1))
                .andExpect(jsonPath("$.meta.minyanim[0].id").value("MIN-A1"))
                .andExpect(jsonPath("$.meta.minyanim[0].type").value("SHACHARIS"))
                .andExpect(jsonPath("$.meta.minyanim[0].display").value("Shacharis"));
        assertThat(locations.findById("LOC-A1")).isPresent();
    }

    @Test
    void locationAuthorizationAndNotFound() throws Exception {
        mvc.perform(api(get(BASE + "/locations"))).andExpect(status().isUnauthorized());
        mvc.perform(json(post(BASE + "/locations"), null, "{\"name\":\"X\"}")).andExpect(status().isUnauthorized());

        String readOnly = createKey("manager", Set.of(ApiScope.SCHEDULE_READ), Set.of());
        mvc.perform(json(post(BASE + "/locations"), readOnly, "{\"name\":\"X\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("INSUFFICIENT_SCOPE"));
        mvc.perform(api(delete(BASE + "/locations/LOC-A2")).header("Authorization", bearer(readOnly)))
                .andExpect(status().isForbidden());

        // another shul
        mvc.perform(api(get("/api/v1/organizations/ORGB/locations")).header("Authorization", bearer(managerKey)))
                .andExpect(status().isForbidden());
        mvc.perform(json(post("/api/v1/organizations/ORGB/locations"), managerKey, "{\"name\":\"X\"}"))
                .andExpect(status().isForbidden());
        // another shul's location through my shul's path
        mvc.perform(json(patch(BASE + "/locations/LOC-B1"), managerKey, "{\"name\":\"X\"}"))
                .andExpect(status().isNotFound());
        mvc.perform(api(delete(BASE + "/locations/LOC-B1")).header("Authorization", bearer(managerKey)))
                .andExpect(status().isNotFound());
        mvc.perform(api(delete(BASE + "/locations/NOPE")).header("Authorization", bearer(managerKey)))
                .andExpect(status().isNotFound());
        assertThat(locations.findById("LOC-B1")).isPresent();

        // a key restricted to another shul
        String restricted = createKey("superadmin",
                Set.of(ApiScope.SCHEDULE_READ, ApiScope.SHUL_WRITE, ApiScope.MINYANIM_WRITE), Set.of("ORGB"));
        mvc.perform(json(post(BASE + "/locations"), restricted, "{\"name\":\"X\"}")).andExpect(status().isForbidden());
        mvc.perform(api(get(BASE + "/locations")).header("Authorization", bearer(restricted))).andExpect(status().isForbidden());
    }

    // --- minyan create and delete -----------------------------------------------------------------------

    private static String createBody(String locationId) {
        String fixed = "{\"type\":\"FIXED\",\"time\":\"" + NEW_TIME + "\"}";
        return "{\"type\":\"MAARIV\",\"locationId\":\"" + locationId + "\",\"notes\":\"Late\",\"schedule\":{"
                + "\"sunday\":" + fixed + ",\"monday\":" + fixed + ",\"tuesday\":" + fixed + ",\"wednesday\":" + fixed
                + ",\"thursday\":" + fixed + ",\"friday\":" + fixed + ",\"shabbos\":" + fixed
                + ",\"roshChodesh\":" + fixed + ",\"yomTov\":" + fixed + ",\"chanuka\":" + fixed
                + ",\"roshChodeshChanuka\":" + fixed + "}}";
    }

    @Test
    void createMinyanThenItsTimesAppearInThePublicScheduleAndDeleteRemovesThem() throws Exception {
        assertThat(publicStartTimes()).doesNotContain(NEW_TIME);

        String created = mvc.perform(json(post(BASE + "/minyanim"), managerKey, createBody("LOC-A2")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.type").value("MAARIV"))
                .andExpect(jsonPath("$.data.enabled").value(true))
                .andExpect(jsonPath("$.data.locationId").value("LOC-A2"))
                .andExpect(jsonPath("$.data.locationName").value("Beis Medrash"))
                .andExpect(jsonPath("$.data.nusach").value("ASHKENAZ"))
                .andExpect(jsonPath("$.data.notes").value("Late"))
                .andExpect(jsonPath("$.data.schedule.sunday.time").value(NEW_TIME))
                .andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(created, "$.data.id");
        assertThat(minyanim.findById(id).orElseThrow().getOrganizationId()).isEqualTo("ORGA");
        assertThat(publicStartTimes()).contains(NEW_TIME);

        mvc.perform(api(delete(BASE + "/minyanim/" + id)).header("Authorization", bearer(managerKey)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.deleted").value(true))
                .andExpect(jsonPath("$.data.id").value(id));
        assertThat(minyanim.findById(id)).isEmpty();
        assertThat(publicStartTimes()).doesNotContain(NEW_TIME);
    }

    @Test
    void createMinyanWithMinimalBodyDefaultsEverythingElse() throws Exception {
        mvc.perform(json(post(BASE + "/minyanim"), managerKey, "{\"type\":\"mincha\",\"locationId\":\"LOC-A1\","
                + "\"enabled\":false,\"schedule\":{\"friday\":{\"type\":\"DYNAMIC\",\"zman\":\"PLAG_HAMINCHA\",\"offsetMinutes\":-10}}}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.type").value("MINCHA"))
                .andExpect(jsonPath("$.data.enabled").value(false))
                .andExpect(jsonPath("$.data.nusach").value("ASHKENAZ"))
                .andExpect(jsonPath("$.data.schedule.sunday.type").value("NONE"))
                .andExpect(jsonPath("$.data.schedule.friday.type").value("DYNAMIC"))
                .andExpect(jsonPath("$.data.schedule.friday.zman").value("PLAG_HAMINCHA"));
    }

    @Test
    void createMinyanValidation() throws Exception {
        String bad = "{\"type\":\"%s\",\"locationId\":%s}";
        mvc.perform(json(post(BASE + "/minyanim"), managerKey, bad.formatted("BOGUS", "\"LOC-A1\"")))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"));
        mvc.perform(json(post(BASE + "/minyanim"), managerKey, "{\"locationId\":\"LOC-A1\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(json(post(BASE + "/minyanim"), managerKey, "{\"type\":\"MINCHA\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(json(post(BASE + "/minyanim"), managerKey, bad.formatted("MINCHA", "\"LOC-B1\"")))
                .andExpect(status().isBadRequest());
        mvc.perform(json(post(BASE + "/minyanim"), managerKey, bad.formatted("MINCHA", "\"NOPE\"")))
                .andExpect(status().isBadRequest());
        mvc.perform(json(post(BASE + "/minyanim"), managerKey,
                "{\"type\":\"MINCHA\",\"locationId\":\"LOC-A1\",\"nusach\":\"klingon\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(json(post(BASE + "/minyanim"), managerKey,
                "{\"type\":\"MINCHA\",\"locationId\":\"LOC-A1\",\"schedule\":{\"sunday\":{\"type\":\"FIXED\",\"time\":\"25:99\"}}}"))
                .andExpect(status().isBadRequest());
        mvc.perform(json(post(BASE + "/minyanim"), managerKey,
                "{\"type\":\"MINCHA\",\"locationId\":\"LOC-A1\",\"surprise\":1}"))
                .andExpect(status().isBadRequest());
        assertThat(minyanim.findAll()).hasSize(2);
    }

    @Test
    void minyanCreateAndDeleteAuthorization() throws Exception {
        mvc.perform(json(post(BASE + "/minyanim"), null, createBody("LOC-A1"))).andExpect(status().isUnauthorized());
        mvc.perform(api(delete(BASE + "/minyanim/MIN-A1"))).andExpect(status().isUnauthorized());

        String readOnly = createKey("manager", Set.of(ApiScope.SCHEDULE_READ, ApiScope.SHUL_WRITE), Set.of());
        mvc.perform(json(post(BASE + "/minyanim"), readOnly, createBody("LOC-A1")))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.error.code").value("INSUFFICIENT_SCOPE"));
        mvc.perform(api(delete(BASE + "/minyanim/MIN-A1")).header("Authorization", bearer(readOnly)))
                .andExpect(status().isForbidden());

        mvc.perform(json(post("/api/v1/organizations/ORGB/minyanim"), managerKey, createBody("LOC-B1")))
                .andExpect(status().isForbidden());
        mvc.perform(api(delete("/api/v1/organizations/ORGB/minyanim/MIN-B1")).header("Authorization", bearer(managerKey)))
                .andExpect(status().isForbidden());
        // another shul's minyan through my shul's path, and one that does not exist
        mvc.perform(api(delete(BASE + "/minyanim/MIN-B1")).header("Authorization", bearer(managerKey)))
                .andExpect(status().isNotFound());
        mvc.perform(api(delete(BASE + "/minyanim/NOPE")).header("Authorization", bearer(managerKey)))
                .andExpect(status().isNotFound());
        assertThat(minyanim.findById("MIN-B1")).isPresent();
        assertThat(minyanim.findById("MIN-A1")).isPresent();

        String restricted = createKey("superadmin",
                Set.of(ApiScope.SCHEDULE_READ, ApiScope.MINYANIM_WRITE), Set.of("ORGB"));
        mvc.perform(json(post(BASE + "/minyanim"), restricted, createBody("LOC-A1"))).andExpect(status().isForbidden());
        mvc.perform(api(delete(BASE + "/minyanim/MIN-A1")).header("Authorization", bearer(restricted)))
                .andExpect(status().isForbidden());
        assertThat(minyanim.findById("MIN-A1")).isPresent();
    }

    // --- helpers ---------------------------------------------------------------------------------------

    private List<String> publicStartTimes() throws Exception {
        return JsonPath.read(publicSchedule(), "$.data[*].startTime");
    }

    private List<String> publicLocationNames() throws Exception {
        return JsonPath.read(publicSchedule(), "$.data[*].locationName");
    }

    private String publicSchedule() throws Exception {
        return mvc.perform(api(get("/api/v1/organizations/ORGA/schedule")).param("date", LocalDate.now().toString()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    private MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder builder, String key, String body) {
        MockHttpServletRequestBuilder request = api(builder).contentType(MediaType.APPLICATION_JSON).content(body);
        return key == null ? request : request.header("Authorization", bearer(key));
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

    private String createKey(String owner, Set<ApiScope> scopes, Set<String> restriction) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                "superadmin", null, List.of(new SimpleGrantedAuthority(Role.ADMIN.getName()))));
        try {
            String accountId = userRepository.findAll().stream()
                    .filter(u -> owner.equals(u.getUsername())).findFirst().orElseThrow().getId();
            return apiKeys.create(accountId, "test key", false, scopes, restriction).rawKey();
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

    private static Minyan minyan(String id, String orgId, String locationId, String time) {
        return new Minyan(id, MinyanType.SHACHARIS, locationId, orgId, true,
                time, time, time, time, time, time, time, time, time, time, time,
                null, Nusach.ASHKENAZ, "#275ed8", null);
    }

    private static TNMUser account(String id, String username, String organizationId) {
        return TNMUser.builder()
                .id(id)
                .username(username)
                .email(username + "@example.com")
                .encryptedPassword(new BCryptPasswordEncoder().encode("correct-horse-battery"))
                .organizationId(organizationId)
                .roleId(Role.ADMIN.getId())
                .enabled(true)
                .build();
    }
}
