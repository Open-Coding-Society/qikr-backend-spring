package com.open.spring.mvc.calendar;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.open.spring.mvc.calendar.CalendarEventApiRestController.EditRequest;
import com.open.spring.mvc.calendar.CalendarEventApiRestController.EventRequest;
import com.open.spring.mvc.calendar.CalendarEventApiRestController.EventView;

/**
 * The admin page's calendar API: an Admin adds, edits and deletes shared entries (the ones every
 * signed-in account sees, individual ""). SecurityConfig lets only ROLE_ADMIN reach /api/calendar/admin/**.
 * Personal entries and breaks are left to the calendar page's own routes.
 *
 * <p>Like PersonViewController's capstone decisions, each route needs JSON and the X-Origin header the site
 * always sends: that forces a CORS preflight, so a cross-site form cannot reach them (this chain has CSRF
 * disabled and the cookie can be SameSite=None).
 */
@RestController
@RequestMapping("/api/calendar/admin")
public class CalendarAdminApiController {

    private static final int MAX_LENGTH = 255;

    @Autowired
    private CalendarEventService calendarEventService;

    /** POST /api/calendar/admin/events {title, date, description, period}: a new shared entry. */
    @PostMapping(value = "/events", consumes = MediaType.APPLICATION_JSON_VALUE, headers = "X-Origin=client")
    public ResponseEntity<Object> addEntry(@RequestBody EventRequest request) {
        String problem = missing(request.title(), "title", request.date(), "date");
        if (problem == null) {
            problem = tooLong(request.title(), request.description(), request.period());
        }
        if (problem != null) {
            return problem(HttpStatus.BAD_REQUEST, problem);
        }
        LocalDate date = parseDate(request.date());
        if (date == null) {
            return problem(HttpStatus.BAD_REQUEST, "Use YYYY-MM-DD for the date.");
        }
        String title = request.title().trim();
        if (sharedEntry(title, date, -1) != null) {
            return problem(HttpStatus.CONFLICT, "There is already a shared entry with this title on this date.");
        }
        CalendarEventEntity entry = new CalendarEventEntity(date, title, trimmed(request.description()), "event",
                trimmed(request.period()), "", "", "");
        entry.setMain(true); // made on the admin page: a main event, on the public calendar
        return ResponseEntity.ok(EventView.from(calendarEventService.saveEvent(entry)));
    }

    /** PUT /api/calendar/admin/events/{id} {newTitle, description, date, period}: change a shared entry. */
    @PutMapping(value = "/events/{id}", consumes = MediaType.APPLICATION_JSON_VALUE, headers = "X-Origin=client")
    public ResponseEntity<Object> editEntry(@PathVariable int id, @RequestBody EditRequest request) {
        CalendarEventEntity entry = shared(id);
        if (entry == null) {
            return problem(HttpStatus.NOT_FOUND, "No shared entry has this id.");
        }
        String problem = missing(request.newTitle(), "newTitle", request.date(), "date");
        if (problem == null) {
            problem = tooLong(request.newTitle(), request.description(), request.period());
        }
        if (problem != null) {
            return problem(HttpStatus.BAD_REQUEST, problem);
        }
        LocalDate date = parseDate(request.date());
        if (date == null) {
            return problem(HttpStatus.BAD_REQUEST, "Use YYYY-MM-DD for the date.");
        }
        String title = request.newTitle().trim();
        if (sharedEntry(title, date, id) != null) {
            return problem(HttpStatus.CONFLICT, "There is already a shared entry with this title on this date.");
        }
        calendarEventService.updateEventById(id, title, trimmed(request.description()), date, trimmed(request.period()),
                entry.getType(), entry.getClassPeriod(), entry.getGroupName(), "");
        // saving on the admin page makes it a main event, which publishes a shared entry from before isMain
        CalendarEventEntity saved = calendarEventService.getEventById(id);
        if (!saved.isMain()) {
            saved.setMain(true);
            saved = calendarEventService.saveEvent(saved);
        }
        return ResponseEntity.ok(EventView.from(saved));
    }

    /** DELETE /api/calendar/admin/events/{id}: remove a shared entry. */
    @DeleteMapping(value = "/events/{id}", headers = "X-Origin=client")
    public ResponseEntity<Object> deleteEntry(@PathVariable int id) {
        if (shared(id) == null) {
            return problem(HttpStatus.NOT_FOUND, "No shared entry has this id.");
        }
        calendarEventService.deleteEventById(id);
        return ResponseEntity.noContent().build();
    }

    /** The entry with this id when it is a shared one (not personal, not a break), else null. */
    private CalendarEventEntity shared(int id) {
        CalendarEventEntity entry = calendarEventService.getEventById(id);
        return entry != null && isShared(entry) ? entry : null;
    }

    /** Another shared entry with this title (ignoring case) on this date, other than the one with skipId. */
    private CalendarEventEntity sharedEntry(String title, LocalDate date, long skipId) {
        for (CalendarEventEntity entry : calendarEventService.getEventsByDate(date)) {
            if (isShared(entry) && entry.getId() != skipId && entry.getTitle() != null
                    && title.equalsIgnoreCase(entry.getTitle().trim())) {
                return entry;
            }
        }
        return null;
    }

    private static boolean isShared(CalendarEventEntity entry) {
        return !entry.isBreak() && (entry.getIndividual() == null || entry.getIndividual().isBlank());
    }

    private static String missing(String first, String firstName, String second, String secondName) {
        if (first == null || first.isBlank()) {
            return firstName + " is required.";
        }
        if (second == null || second.isBlank()) {
            return secondName + " is required.";
        }
        return null;
    }

    /** The title, description and period columns are the database's default VARCHAR(255). */
    private static String tooLong(String title, String description, String period) {
        String[][] fields = {{"title", title}, {"description", description}, {"period", period}};
        for (String[] field : fields) {
            if (field[1] != null && field[1].trim().length() > MAX_LENGTH) {
                return field[0] + " can be at most " + MAX_LENGTH + " characters.";
            }
        }
        return null;
    }

    private static LocalDate parseDate(String value) {
        try {
            return LocalDate.parse(value.trim());
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static String trimmed(String value) {
        return value == null ? "" : value.trim();
    }

    private static ResponseEntity<Object> problem(HttpStatus status, String message) {
        return ResponseEntity.status(status).body(Map.of("message", message));
    }
}
