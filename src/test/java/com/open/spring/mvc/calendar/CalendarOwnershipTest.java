package com.open.spring.mvc.calendar;

import static com.open.spring.mvc.calendar.CalendarEventApiRestControllerTest.signIn;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.fasterxml.jackson.databind.SerializationFeature;

/**
 * Who may see and change which calendar entries: the main events (shared, no individual) are public and only an
 * Admin changes them; a personal item is its owner's alone. Who may call each route is SecurityConfig's (see
 * SampleLabels); these check what the handlers do with the signed-in account.
 */
public class CalendarOwnershipTest {

    @Mock
    private CalendarEventService calendarEventService;

    @InjectMocks
    private CalendarEventApiRestController controller;

    private MockMvc mvc;

    private static final LocalDate DAY = LocalDate.of(2026, 12, 18);
    private static final String[] STUDENT = {"ROLE_USER", "ROLE_STUDENT"};
    private static final String[] ADMIN = {"ROLE_USER", "ROLE_ADMIN"};

    private CalendarEventEntity main;
    private CalendarEventEntity hopsTask;
    private CalendarEventEntity nikosTask;
    private CalendarEventEntity appointment;
    private CalendarEventEntity winterBreak;
    private CalendarEventEntity legacyShared;

    @BeforeEach
    public void setup() {
        MockitoAnnotations.openMocks(this);
        mvc = MockMvcBuilders.standaloneSetup(controller)
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(Jackson2ObjectMapperBuilder.json()
                        .featuresToDisable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS).build()))
                .build();
        main = entry(1, "Demo day", "event", "", "");
        main.setMain(true);
        // a shared entry a student saved on the old page (individual ""), from before isMain: never public
        legacyShared = entry(6, "Team A: finish rubric", "event", "", "Team A");
        hopsTask = entry(2, "Demo day", "event", "hop", "Team A");
        nikosTask = entry(3, "Grade quizzes", "event", "niko", "");
        appointment = entry(4, "Office hours", "appointment", "", "P3 group");
        winterBreak = new CalendarEventEntity(DAY, "Winter Break", "School is out", true);
        ReflectionTestUtils.setField(winterBreak, "id", 5L);
        when(calendarEventService.getAllEvents()).thenReturn(List.of(main, hopsTask, nikosTask, appointment, winterBreak, legacyShared));
        when(calendarEventService.getEventsByDate(DAY)).thenReturn(List.of(main, hopsTask, nikosTask, appointment, winterBreak, legacyShared));
        when(calendarEventService.getEventById(anyInt())).thenAnswer(call -> List.of(main, hopsTask, nikosTask, appointment, winterBreak, legacyShared)
                .stream().filter(e -> e.getId() == ((Integer) call.getArgument(0)).longValue()).findFirst().orElse(null));
        when(calendarEventService.deleteEventById(anyInt())).thenReturn(true);
        when(calendarEventService.updateEventById(anyInt(), any(), any(), any(), any(), any(), any(), any(), any())).thenReturn(true);
        when(calendarEventService.saveEvent(any())).thenAnswer(call -> call.getArgument(0));
    }

    @AfterEach
    public void signOut() {
        SecurityContextHolder.clearContext();
    }

    private static CalendarEventEntity entry(long id, String title, String type, String individual, String groupName) {
        CalendarEventEntity event = new CalendarEventEntity(DAY, title, "About " + title, type, "CSP", "P3", groupName, individual);
        ReflectionTestUtils.setField(event, "id", id);
        return event;
    }

    @Test
    public void thePublicCalendarHasOnlyMainEventsAndTheirPublicFields() throws Exception {
        // signed out: no user at all
        String body = mvc.perform(get("/api/calendar/public/events"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].title").value("Demo day"))
                .andExpect(jsonPath("$[1].break").value(true))
                .andReturn().getResponse().getContentAsString();
        for (String hidden : List.of("individual", "classPeriod", "groupName", "hop", "niko", "Office hours", "Team A", "rubric")) {
            assertFalse(body.contains(hidden), "the public calendar must not carry " + hidden);
        }
    }

    @Test
    public void thePersonalCalendarIsOnlyTheCallersOwnItems() throws Exception {
        signIn("hop", STUDENT);
        mvc.perform(get("/api/calendar/personal/events"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(2))
                .andExpect(jsonPath("$[0].individual").value("hop"));
        signIn("niko", "ROLE_USER", "ROLE_TEACHER");
        mvc.perform(get("/api/calendar/personal/events"))
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(3));
    }

    @Test
    public void thePersonalCalendarNeedsASignIn() throws Exception {
        mvc.perform(get("/api/calendar/personal/events")).andExpect(status().isUnauthorized());
    }

    @Test
    public void aStudentCannotChangeAMainEventOrSomeoneElsesItem() throws Exception {
        signIn("hop", STUDENT);
        for (int id : new int[] {1, 3, 4}) {
            mvc.perform(put("/api/calendar/edit/" + id).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"newTitle\":\"x\",\"description\":\"x\",\"date\":\"2026-12-18\",\"period\":\"CSP\"}"))
                    .andExpect(status().isForbidden());
            mvc.perform(delete("/api/calendar/delete/" + id)).andExpect(status().isForbidden());
        }
        verify(calendarEventService, never()).updateEventById(anyInt(), any(), any(), any(), any(), any(), any(), any(), any());
        verify(calendarEventService, never()).deleteEventById(anyInt());
    }

    @Test
    public void anOwnerChangesTheirOwnItemAndCannotGiveItAway() throws Exception {
        signIn("hop", STUDENT);
        mvc.perform(put("/api/calendar/edit/2").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"newTitle\":\"Demo day prep\",\"description\":\"x\",\"date\":\"2026-12-18\",\"period\":\"CSP\",\"individual\":\"\"}"))
                .andExpect(status().isOk());
        verify(calendarEventService).updateEventById(2, "Demo day prep", "x", DAY, "CSP", "event", "P3", "Team A", "hop");
        mvc.perform(delete("/api/calendar/delete/2")).andExpect(status().isOk());
        verify(calendarEventService).deleteEventById(2);
    }

    @Test
    public void anAdminChangesMainEventsButNotSomeoneElsesItem() throws Exception {
        signIn("toby", ADMIN);
        mvc.perform(put("/api/calendar/edit/1").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"newTitle\":\"Demo day\",\"description\":\"Moved\",\"date\":\"2026-12-18\",\"period\":\"CSP\"}"))
                .andExpect(status().isOk());
        mvc.perform(delete("/api/calendar/delete/3")).andExpect(status().isForbidden());
        verify(calendarEventService, never()).deleteEventById(3);
    }

    @Test
    public void whatAStudentAddsIsAlwaysTheirOwn() throws Exception {
        signIn("hop", STUDENT);
        for (String individual : List.of("\"\"", "\"niko\"")) {
            mvc.perform(post("/api/calendar/add_event").contentType(MediaType.APPLICATION_JSON)
                            .content("{\"title\":\"Study\",\"date\":\"2026-12-19\",\"individual\":" + individual + "}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.individual").value("hop"));
        }
        mvc.perform(post("/api/calendar/add_bulk").contentType(MediaType.APPLICATION_JSON)
                        .content("[{\"title\":\"Bulk\",\"date\":\"2026-12-20\",\"individual\":\"\"}]"))
                .andExpect(status().isOk());
        ArgumentCaptor<CalendarEventEntity> saved = ArgumentCaptor.forClass(CalendarEventEntity.class);
        verify(calendarEventService, org.mockito.Mockito.atLeastOnce()).saveEvent(saved.capture());
        saved.getAllValues().forEach(event -> assertEquals("hop", event.getIndividual()));
    }

    @Test
    public void anAdminCanAddAMainEvent() throws Exception {
        signIn("toby", ADMIN);
        mvc.perform(post("/api/calendar/add_event").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Showcase\",\"date\":\"2026-12-21\",\"individual\":\"\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.individual").value(""))
                .andExpect(jsonPath("$.main").value(true));
    }

    @Test
    public void anAdminRestoringABackupKeepsEachItemsOwner() throws Exception {
        signIn("toby", ADMIN);
        mvc.perform(post("/api/calendar/add_bulk").contentType(MediaType.APPLICATION_JSON)
                        .content("[{\"title\":\"Study\",\"date\":\"2026-12-20\",\"individual\":\"hop\"},"
                                + "{\"title\":\"Showcase\",\"date\":\"2026-12-21\",\"individual\":\"\"}]"))
                .andExpect(status().isOk());
        ArgumentCaptor<CalendarEventEntity> saved = ArgumentCaptor.forClass(CalendarEventEntity.class);
        verify(calendarEventService, org.mockito.Mockito.times(2)).saveEvent(saved.capture());
        assertEquals(List.of("hop", ""), saved.getAllValues().stream().map(CalendarEventEntity::getIndividual).toList());
    }

    @Test
    public void anAdminsMainEventNeverTakesOverSomeonesItemWithTheSameTitle() throws Exception {
        signIn("toby", ADMIN);
        // hop has a personal "Demo day" on DAY too; the Admin's shared one updates only the shared "Demo day"
        mvc.perform(post("/api/calendar/add_event").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Demo day\",\"date\":\"2026-12-18\",\"individual\":\"\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(1))
                .andExpect(jsonPath("$.main").value(true));
        assertEquals("hop", hopsTask.getIndividual());
    }

    @Test
    public void aRestoreKeepsSharedEntriesSharedAndOnlyBackedUpMainEventsMain() throws Exception {
        signIn("toby", ADMIN);
        mvc.perform(post("/api/calendar/add_bulk").contentType(MediaType.APPLICATION_JSON)
                        .content("[{\"title\":\"Imported plan\",\"date\":\"2026-12-20\"},"
                                + "{\"title\":\"Showcase\",\"date\":\"2026-12-21\",\"individual\":\"\",\"main\":true}]"))
                .andExpect(status().isOk());
        ArgumentCaptor<CalendarEventEntity> saved = ArgumentCaptor.forClass(CalendarEventEntity.class);
        verify(calendarEventService, org.mockito.Mockito.times(2)).saveEvent(saved.capture());
        assertEquals(List.of("", ""), saved.getAllValues().stream().map(CalendarEventEntity::getIndividual).toList());
        assertEquals(List.of(false, true), saved.getAllValues().stream().map(CalendarEventEntity::isMain).toList());
    }

    @Test
    public void addingNeedsASignIn() throws Exception {
        mvc.perform(post("/api/calendar/add_event").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Study\",\"date\":\"2026-12-19\"}"))
                .andExpect(status().isUnauthorized());
        verify(calendarEventService, never()).saveEvent(any());
    }

    @Test
    public void deletingByTitleTakesOnlyWhatTheCallerMayChange() throws Exception {
        signIn("hop", STUDENT);
        mvc.perform(delete("/api/calendar/delete_event").contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"Demo day\"}"))
                .andExpect(status().isOk());
        verify(calendarEventService).deleteEventById(2);
        verify(calendarEventService, never()).deleteEventById(1);
        mvc.perform(delete("/api/calendar/delete_events").contentType(MediaType.APPLICATION_JSON).content("{\"titles\":[\"Grade quizzes\"]}"))
                .andExpect(jsonPath("$.deleted").value(0));
        verify(calendarEventService, never()).deleteEventById(3);
    }
}
