package com.open.spring.mvc.calendar;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.fasterxml.jackson.databind.SerializationFeature;

/** The admin page's calendar API: shared entries only. Who may call it is SecurityConfig's (see SampleLabels). */
public class CalendarAdminApiControllerTest {

    @Mock
    private CalendarEventService calendarEventService;

    @InjectMocks
    private CalendarAdminApiController controller;

    private MockMvc mvc;

    private static final LocalDate DAY = LocalDate.of(2026, 12, 18);

    @BeforeEach
    public void setup() {
        MockitoAnnotations.openMocks(this);
        mvc = MockMvcBuilders.standaloneSetup(controller)
                .setMessageConverters(new MappingJackson2HttpMessageConverter(Jackson2ObjectMapperBuilder.json()
                        .featuresToDisable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS).build()))
                .build();
    }

    private static CalendarEventEntity entry(long id, String title, String individual) {
        CalendarEventEntity event = new CalendarEventEntity(DAY, title, "Bring a laptop", "event", "CSP", "", "", individual);
        ReflectionTestUtils.setField(event, "id", id);
        return event;
    }

    @Test
    public void addingMakesASharedEntryWhateverTheBodySays() throws Exception {
        when(calendarEventService.getEventsByDate(DAY)).thenReturn(List.of());
        when(calendarEventService.saveEvent(any())).thenAnswer(call -> call.getArgument(0));

        mvc.perform(post("/api/calendar/admin/events").contentType(MediaType.APPLICATION_JSON).header("X-Origin", "client")
                .content("{\"title\":\" Demo day \",\"date\":\"2026-12-18\",\"description\":\"Bring a laptop\",\"period\":\"CSP\",\"individual\":\"toby\",\"type\":\"appointment\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("Demo day"))
                .andExpect(jsonPath("$.date").value("2026-12-18"));

        ArgumentCaptor<CalendarEventEntity> saved = ArgumentCaptor.forClass(CalendarEventEntity.class);
        verify(calendarEventService).saveEvent(saved.capture());
        assertEquals("", saved.getValue().getIndividual());
        assertEquals("event", saved.getValue().getType());
        assertEquals(true, saved.getValue().isMain());
    }

    @Test
    public void addingRefusesAMissingTitleABadDateOrALongTitle() throws Exception {
        mvc.perform(post("/api/calendar/admin/events").contentType(MediaType.APPLICATION_JSON).header("X-Origin", "client")
                .content("{\"date\":\"2026-12-18\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("title is required."));
        mvc.perform(post("/api/calendar/admin/events").contentType(MediaType.APPLICATION_JSON).header("X-Origin", "client")
                .content("{\"title\":\"Demo\",\"date\":\"18/12/2026\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/calendar/admin/events").contentType(MediaType.APPLICATION_JSON).header("X-Origin", "client")
                .content("{\"title\":\"" + "x".repeat(256) + "\",\"date\":\"2026-12-18\"}"))
                .andExpect(status().isBadRequest());
        verify(calendarEventService, never()).saveEvent(any());
    }

    @Test
    public void addingRefusesASharedEntryWithTheSameTitleAndDate() throws Exception {
        when(calendarEventService.getEventsByDate(DAY)).thenReturn(List.of(entry(3, "Demo Day", "")));

        mvc.perform(post("/api/calendar/admin/events").contentType(MediaType.APPLICATION_JSON).header("X-Origin", "client")
                .content("{\"title\":\"demo day\",\"date\":\"2026-12-18\"}"))
                .andExpect(status().isConflict());
        verify(calendarEventService, never()).saveEvent(any());
    }

    @Test
    public void aPersonalEntryWithTheSameTitleIsNotADuplicate() throws Exception {
        when(calendarEventService.getEventsByDate(DAY)).thenReturn(List.of(entry(3, "Demo day", "hop")));
        when(calendarEventService.saveEvent(any())).thenAnswer(call -> call.getArgument(0));

        mvc.perform(post("/api/calendar/admin/events").contentType(MediaType.APPLICATION_JSON).header("X-Origin", "client")
                .content("{\"title\":\"Demo day\",\"date\":\"2026-12-18\"}"))
                .andExpect(status().isOk());
    }

    @Test
    public void editingChangesASharedEntryAndKeepsItShared() throws Exception {
        CalendarEventEntity shared = entry(7, "Demo day", "");
        when(calendarEventService.getEventById(7)).thenReturn(shared);
        when(calendarEventService.getEventsByDate(DAY)).thenReturn(List.of(shared));
        when(calendarEventService.saveEvent(any())).thenAnswer(call -> call.getArgument(0));

        mvc.perform(put("/api/calendar/admin/events/7").contentType(MediaType.APPLICATION_JSON).header("X-Origin", "client")
                .content("{\"newTitle\":\"Demo day\",\"date\":\"2026-12-18\",\"description\":\"Moved\",\"period\":\"CSA\",\"individual\":\"toby\"}"))
                .andExpect(status().isOk());

        verify(calendarEventService).updateEventById(eq(7), eq("Demo day"), eq("Moved"), eq(DAY), eq("CSA"),
                eq("event"), eq(""), eq(""), eq(""));
    }

    @Test
    public void editingOrDeletingAPersonalEntryOrABreakIsNotFound() throws Exception {
        when(calendarEventService.getEventById(8)).thenReturn(entry(8, "My task", "hop"));
        CalendarEventEntity breakDay = entry(9, "Winter Break", "");
        ReflectionTestUtils.setField(breakDay, "isBreak", true);
        when(calendarEventService.getEventById(9)).thenReturn(breakDay);

        for (int id : new int[] {8, 9, 404}) {
            mvc.perform(put("/api/calendar/admin/events/" + id).contentType(MediaType.APPLICATION_JSON).header("X-Origin", "client")
                    .content("{\"newTitle\":\"x\",\"date\":\"2026-12-18\"}"))
                    .andExpect(status().isNotFound());
            mvc.perform(delete("/api/calendar/admin/events/" + id).header("X-Origin", "client"))
                    .andExpect(status().isNotFound());
        }
        verify(calendarEventService, never()).updateEventById(anyInt(), anyString(), anyString(), any(), anyString(),
                anyString(), anyString(), anyString(), anyString());
        verify(calendarEventService, never()).deleteEventById(anyInt());
    }

    @Test
    public void editingRefusesATitleAnotherSharedEntryHasThatDay() throws Exception {
        CalendarEventEntity shared = entry(7, "Demo day", "");
        when(calendarEventService.getEventById(7)).thenReturn(shared);
        when(calendarEventService.getEventsByDate(DAY)).thenReturn(List.of(shared, entry(8, "Showcase", "")));

        mvc.perform(put("/api/calendar/admin/events/7").contentType(MediaType.APPLICATION_JSON).header("X-Origin", "client")
                .content("{\"newTitle\":\"Showcase\",\"date\":\"2026-12-18\"}"))
                .andExpect(status().isConflict());
    }

    @Test
    public void aRequestWithoutJsonOrTheSiteHeaderNeverReachesTheService() throws Exception {
        // a cross-site form can send neither: it would be form-encoded and carry no X-Origin header
        mvc.perform(post("/api/calendar/admin/events").contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .header("X-Origin", "client").param("title", "Demo").param("date", "2026-12-18"))
                .andExpect(status().isUnsupportedMediaType());
        mvc.perform(post("/api/calendar/admin/events").contentType(MediaType.APPLICATION_JSON)
                .content("{\"title\":\"Demo\",\"date\":\"2026-12-18\"}"))
                .andExpect(status().is4xxClientError());
        mvc.perform(put("/api/calendar/admin/events/7").contentType(MediaType.APPLICATION_JSON)
                .content("{\"newTitle\":\"Demo\",\"date\":\"2026-12-18\"}"))
                .andExpect(status().is4xxClientError());
        mvc.perform(delete("/api/calendar/admin/events/7")).andExpect(status().is4xxClientError());
        verify(calendarEventService, never()).saveEvent(any());
        verify(calendarEventService, never()).getEventById(anyInt());
        verify(calendarEventService, never()).deleteEventById(anyInt());
    }

    @Test
    public void deletingRemovesASharedEntry() throws Exception {
        when(calendarEventService.getEventById(7)).thenReturn(entry(7, "Demo day", ""));

        mvc.perform(delete("/api/calendar/admin/events/7").header("X-Origin", "client")).andExpect(status().isNoContent());
        verify(calendarEventService).deleteEventById(7);
    }
}
