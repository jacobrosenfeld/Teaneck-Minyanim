package com.tbdev.teaneckminyanim.controllers;

import com.tbdev.teaneckminyanim.enums.Nusach;
import com.tbdev.teaneckminyanim.enums.Role;
import com.tbdev.teaneckminyanim.minyan.MinyanType;
import com.tbdev.teaneckminyanim.model.Location;
import com.tbdev.teaneckminyanim.model.Organization;
import com.tbdev.teaneckminyanim.model.OrganizationCalendarEntry;
import com.tbdev.teaneckminyanim.model.TNMUser;
import com.tbdev.teaneckminyanim.repo.CalendarEventRepository;
import com.tbdev.teaneckminyanim.repo.LocationRepository;
import com.tbdev.teaneckminyanim.repo.OrganizationCalendarEntryRepository;
import com.tbdev.teaneckminyanim.repo.OrganizationRepository;
import com.tbdev.teaneckminyanim.repo.TNMUserRepository;
import com.tbdev.teaneckminyanim.service.calendar.CalendarImportService;
import com.tbdev.teaneckminyanim.service.recaptcha.RecaptchaService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.time.LocalDate;
import java.time.LocalTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The panel's calendar entry actions through the real stack with CSRF, with the remote import mocked. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:calendar-entry-panel;MODE=MariaDB;DB_CLOSE_DELAY=-1",
        "spring.datasource.driverClassName=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect",
        "logging.level.org.springframework.web=INFO",
        "superadmin.email="
})
@AutoConfigureMockMvc
class CalendarEntryPanelFullStackTest {
    @Autowired private MockMvc mvc;
    @Autowired private TNMUserRepository users;
    @Autowired private OrganizationRepository organizations;
    @Autowired private LocationRepository locations;
    @Autowired private CalendarEventRepository calendarEvents;
    @Autowired private OrganizationCalendarEntryRepository entries;

    @MockitoBean private RecaptchaService recaptchaService;
    @MockitoBean private CalendarImportService importService;

    private Long entryId;

    @BeforeEach
    void seed() {
        calendarEvents.deleteAll();
        entries.deleteAll();
        users.deleteAll();
        locations.deleteAll();
        organizations.deleteAll();
        Organization a = shul("CA", "Cal A", "cal-a");
        a.setCalendar("https://example.com/a.csv");
        organizations.save(a);
        organizations.save(shul("CB", "Cal B", "cal-b"));
        locations.save(new Location("CLA", "Main", "CA"));
        locations.save(new Location("CLB", "Other", "CB"));
        users.save(account("CMGR", "cal-mgr", Role.ADMIN));
        users.save(account("CUSR", "cal-user", Role.USER));
        entryId = entries.save(OrganizationCalendarEntry.builder().organizationId("CA").date(LocalDate.now())
                .startTime(LocalTime.of(18, 0)).title("Mincha").fingerprint("panel-fp")
                .classification(MinyanType.MINCHA).enabled(true).build()).getId();
    }

    private static RequestPostProcessor as(String username, Role role) {
        return user(username).authorities(new SimpleGrantedAuthority(role.getName()));
    }

    private static RequestPostProcessor mgr() {
        return as("cal-mgr", Role.ADMIN);
    }

    @Test
    void toggleRedirectFlipsTheEntry() throws Exception {
        mvc.perform(post("/admin/CA/calendar-entries/" + entryId + "/toggle").with(mgr()).with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/admin/CA/calendar-entries?successMessage=Entry+disabled"));
        OrganizationCalendarEntry saved = entries.findById(entryId).orElseThrow();
        assertThat(saved.isEnabled()).isFalse();
        assertThat(saved.isEnabledManuallySet()).isTrue();

        mvc.perform(post("/admin/CA/calendar-entries/" + entryId + "/toggle").with(mgr()).with(csrf())
                        .param("returnTo", "/admin/CA/calendar-entries?sortBy=date"))
                .andExpect(redirectedUrl("/admin/CA/calendar-entries?sortBy=date&successMessage=Entry+enabled"));
        assertThat(entries.findById(entryId).orElseThrow().isEnabled()).isTrue();
    }

    @Test
    void toggleAjaxReturnsJson() throws Exception {
        mvc.perform(post("/admin/CA/calendar-entries/" + entryId + "/toggle").with(mgr()).with(csrf())
                        .header("X-Requested-With", "XMLHttpRequest"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.enabled").value(false))
                .andExpect(jsonPath("$.entryId").value(entryId))
                .andExpect(jsonPath("$.message").value("Entry disabled"));

        mvc.perform(post("/admin/CA/calendar-entries/999999/toggle").with(mgr()).with(csrf())
                        .header("Accept", "application/json"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.message").value("Entry not found"));
    }

    @Test
    void toggleRequiresCsrf() throws Exception {
        mvc.perform(post("/admin/CA/calendar-entries/" + entryId + "/toggle").with(mgr()))
                .andExpect(status().isForbidden());
        assertThat(entries.findById(entryId).orElseThrow().isEnabled()).isTrue();
    }

    @Test
    void updateLocationSetsAndClears() throws Exception {
        mvc.perform(post("/admin/CA/calendar-entries/" + entryId + "/update-location").with(mgr()).with(csrf())
                        .param("locationId", "CLA").header("X-Requested-With", "XMLHttpRequest"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.locationName").value("Main"))
                .andExpect(jsonPath("$.locationManuallyEdited").value(true));
        OrganizationCalendarEntry saved = entries.findById(entryId).orElseThrow();
        assertThat(saved.getLocation()).isEqualTo("Main");
        assertThat(saved.getManuallyEditedBy()).isEqualTo("cal-mgr");

        mvc.perform(post("/admin/CA/calendar-entries/" + entryId + "/update-location").with(mgr()).with(csrf())
                        .param("locationId", ""))
                .andExpect(redirectedUrl("/admin/CA/calendar-entries?successMessage=Location+cleared"));
        assertThat(entries.findById(entryId).orElseThrow().getLocation()).isNull();
    }

    @Test
    void updateLocationRejectsAnotherShulsLocation() throws Exception {
        mvc.perform(post("/admin/CA/calendar-entries/" + entryId + "/update-location").with(mgr()).with(csrf())
                        .param("locationId", "CLB").header("X-Requested-With", "XMLHttpRequest"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Location not found"));
        assertThat(entries.findById(entryId).orElseThrow().isLocationManuallyEdited()).isFalse();
    }

    @Test
    void plainUserCannotImportOrReimport() throws Exception {
        mvc.perform(post("/admin/CA/calendar/import").with(as("cal-user", Role.USER)).with(csrf()))
                .andExpect(status().isForbidden());
        mvc.perform(post("/admin/CA/calendar/reimport-all").with(as("cal-user", Role.USER)).with(csrf()))
                .andExpect(status().isForbidden());
        verify(importService, never()).importCalendarForOrganization(anyString());
        assertThat(entries.count()).isEqualTo(1);
    }

    @Test
    void managerImportShowsCountsAndFailures() throws Exception {
        CalendarImportService.ImportResult ok = new CalendarImportService.ImportResult();
        ok.success = true;
        ok.newEntries = 3;
        ok.updatedEntries = 2;
        ok.duplicatesSkipped = 1;
        when(importService.importCalendarForOrganization("CA")).thenReturn(ok);
        mvc.perform(post("/admin/CA/calendar/import").with(mgr()).with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/admin/CA/calendar-entries?successMessage=Import+successful%3A+3+new%2C+2+updated%2C+1+duplicates+skipped"));

        CalendarImportService.ImportResult failed = new CalendarImportService.ImportResult();
        failed.success = false;
        failed.errorMessage = "HTTP 500";
        when(importService.importCalendarForOrganization("CA")).thenReturn(failed);
        mvc.perform(post("/admin/CA/calendar/import").with(mgr()).with(csrf()))
                .andExpect(redirectedUrl("/admin/CA/calendar-entries?errorMessage=Import+failed%3A+HTTP+500"));
    }

    @Test
    void reimportDeletesEntriesThenImports() throws Exception {
        CalendarImportService.ImportResult ok = new CalendarImportService.ImportResult();
        ok.success = true;
        ok.newEntries = 5;
        when(importService.importCalendarForOrganization("CA")).thenReturn(ok);

        mvc.perform(post("/admin/CA/calendar/reimport-all").with(mgr()).with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/admin/CA/calendar-entries?successMessage=Reimport+complete:+5+entries+imported"));
        assertThat(entries.findByOrganizationIdOrderByDateDesc("CA")).isEmpty();
        verify(importService).importCalendarForOrganization("CA");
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

    private static TNMUser account(String id, String username, Role role) {
        return TNMUser.builder().id(id).username(username).email(username + "@example.com")
                .encryptedPassword("x").organizationId("CA").roleId(role.getId()).enabled(true).build();
    }
}
