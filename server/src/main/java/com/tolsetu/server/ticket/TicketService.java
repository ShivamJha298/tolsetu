package com.tolsetu.server.ticket;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.tolsetu.server.audit.AuditService;
import com.tolsetu.server.common.ApiProblemException;
import com.tolsetu.server.common.FieldViolation;
import com.tolsetu.server.common.RequestValidationException;
import com.tolsetu.server.common.SqlErrors;
import com.tolsetu.server.common.VehicleNumbers;

/**
 * Ticket queries, plate correction and cancel. Corrections and cancels use the ticket's {@code @Version} (the client
 * sends the version it saw) and write their audit row in the same transaction. Weights are never touched here.
 */
@Service
@Transactional(readOnly = true)
public class TicketService {

	public static final int MAX_PAGE_SIZE = 100;

	static final ZoneId SITE_ZONE = ZoneId.of("Asia/Kolkata");

	static final Duration MAX_STALE_AGE = Duration.ofDays(365);

	static final int MAX_REASON_LENGTH = 255;

	/** Sort keys the list accepts, mapped to the entity property they sort by. */
	static final Map<String, String> SORTS = Map.of("openedAt", "openedAt", "closedAt", "closedAt", "vehicleNo",
			"vehicleNo", "status", "status", "netWeightKg", "netWeightKg");

	private static final Instant EARLIEST = Instant.parse("1970-01-01T00:00:00Z");

	private static final Instant LATEST = Instant.parse("9999-01-01T00:00:00Z");

	private final WeighingTicketRepository tickets;

	private final TicketSummaryRepository summaries;

	private final AuditService audit;

	private final JdbcClient jdbc;

	private final Clock clock;

	private final TicketProperties properties;

	TicketService(WeighingTicketRepository tickets, TicketSummaryRepository summaries, AuditService audit,
			JdbcClient jdbc, Clock clock, TicketProperties properties) {
		this.tickets = tickets;
		this.summaries = summaries;
		this.audit = audit;
		this.jdbc = jdbc;
		this.clock = clock;
		this.properties = properties;
	}

	// ---- queries

	/** @param from first day (Asia/Kolkata), inclusive; @param to last day (Asia/Kolkata), inclusive; both optional */
	public Page<TicketListItem> list(LocalDate from, LocalDate to, String vehicle, TicketStatus status, String sort,
			int page, int size) {
		List<FieldViolation> problems = new ArrayList<>();
		if (from != null && to != null && from.isAfter(to)) {
			problems.add(new FieldViolation("from", "must not be after 'to'"));
		}
		String plate = null;
		if (vehicle != null) {
			plate = VehicleNumbers.normalize(vehicle).orElse(null);
			if (plate == null) {
				problems.add(new FieldViolation("vehicle", "is not a valid vehicle number"));
			}
		}
		Sort order = parseSort(sort, problems);
		if (!problems.isEmpty()) {
			throw new RequestValidationException(problems);
		}
		Instant start = from == null ? EARLIEST : from.atStartOfDay(SITE_ZONE).toInstant();
		Instant end = to == null ? LATEST : to.plusDays(1).atStartOfDay(SITE_ZONE).toInstant();
		return summaries
			.search(start, end, status == null ? null : status.name(), plate, PageRequest.of(page, size, order))
			.map(TicketListItem::of);
	}

	private static Sort parseSort(String sort, List<FieldViolation> problems) {
		Sort tiebreak = Sort.by(Sort.Direction.DESC, "id");
		if (sort == null || sort.isBlank()) {
			return Sort.by(Sort.Direction.DESC, "openedAt").and(tiebreak);
		}
		String[] parts = sort.split(",", -1);
		String property = SORTS.get(parts[0]);
		Sort.Direction direction = Sort.Direction.ASC;
		boolean ok = property != null && parts.length <= 2;
		if (ok && parts.length == 2) {
			if ("desc".equalsIgnoreCase(parts[1])) {
				direction = Sort.Direction.DESC;
			}
			else if (!"asc".equalsIgnoreCase(parts[1])) {
				ok = false;
			}
		}
		if (!ok) {
			problems.add(new FieldViolation("sort",
					"must be one of " + SORTS.keySet().stream().sorted().toList() + ", optionally followed by ,asc or ,desc"));
			return Sort.unsorted();
		}
		return Sort.by(direction, property).and(tiebreak);
	}

	public TicketView detail(long id) {
		WeighingTicket ticket = tickets.findById(id).orElseThrow(TicketService::notFound);
		TicketSummary summary = summaries.findById(id).orElseThrow(TicketService::notFound);
		List<LinkedCapture> captures = jdbc.sql("""
				SELECT k.seq, c.event_id, c.weight_kg, c.captured_at, c.plate_detected, c.plate_confidence, c.photo_key
				FROM ticket_capture k JOIN weight_capture c ON c.event_id = k.capture_id
				WHERE k.ticket_id = :id ORDER BY k.seq
				""")
			.param("id", id)
			.query((rs, n) -> new LinkedCapture(rs.getInt(1), rs.getObject(2, java.util.UUID.class), rs.getInt(3),
					rs.getObject(4, OffsetDateTime.class).toInstant(), rs.getString(5), rs.getBigDecimal(6),
					rs.getString(7)))
			.list();
		return new TicketView(ticket.getId(), ticket.getWeighbridgeId(), ticket.getVehicleNo(),
				ticket.getStatus().name(), ticket.getOpenedAt(), ticket.getClosedAt(), ticket.getCancelledAt(),
				ticket.getVersion(), summary.getFirstWeightKg(), summary.getSecondWeightKg(), summary.getNetWeightKg(),
				captures, audit.list(id));
	}

	/** Report only: OPEN tickets opened strictly before {@code now - olderThan}. Changes nothing. */
	public Page<TicketListItem> stale(String olderThan, int page, int size) {
		Duration age = properties.staleAfter();
		if (olderThan != null) {
			try {
				age = Duration.parse(olderThan);
			}
			catch (java.time.format.DateTimeParseException ex) {
				throw new RequestValidationException(List
					.of(new FieldViolation("olderThan", "must be an ISO-8601 duration such as PT12H")));
			}
			if (age.isNegative() || age.isZero() || age.compareTo(MAX_STALE_AGE) > 0) {
				throw new RequestValidationException(
						List.of(new FieldViolation("olderThan", "must be positive and at most P365D")));
			}
		}
		Instant cutoff = clock.instant().minus(age);
		return summaries
			.findStale(cutoff, PageRequest.of(page, size, Sort.by("openedAt").ascending().and(Sort.by("id"))))
			.map(TicketListItem::of);
	}

	// ---- commands

	/**
	 * Correct the vehicle number of an OPEN or CLOSED ticket. Check order: validation, CANCELLED, stale version,
	 * same plate (a no-op: no change and no audit row), a collision with another OPEN ticket.
	 */
	@Transactional
	public TicketView correctVehicle(long id, CorrectVehicleRequest request, String actor) {
		List<FieldViolation> problems = new ArrayList<>();
		String plate = VehicleNumbers.normalize(request.vehicleNo()).orElse(null);
		if (plate == null) {
			problems.add(new FieldViolation("vehicleNo",
					"must be 6 to 15 letters or digits (spaces and hyphens are ignored)"));
		}
		String reason = validateReason(request.reason(), problems);
		validateVersion(request.version(), problems);
		if (!problems.isEmpty()) {
			throw new RequestValidationException(problems);
		}
		WeighingTicket ticket = tickets.findById(id).orElseThrow(TicketService::notFound);
		if (ticket.getStatus() == TicketStatus.CANCELLED) {
			throw new ApiProblemException(HttpStatus.CONFLICT, "ticket-cancelled",
					"The vehicle of a cancelled ticket cannot be corrected");
		}
		requireVersion(ticket, request.version());
		if (ticket.getVehicleNo().equals(plate)) {
			return detail(id);
		}
		if (ticket.getStatus() == TicketStatus.OPEN && tickets.existsByWeighbridgeIdAndVehicleNoAndStatus(
				ticket.getWeighbridgeId(), plate, TicketStatus.OPEN)) {
			throw openTicketExists();
		}
		String old = ticket.getVehicleNo();
		ticket.correctVehicle(plate);
		flushTicket();
		audit.record(id, "VEHICLE_CORRECTED", old, plate, reason, actor);
		return detail(id);
	}

	/** Cancel an OPEN or CLOSED ticket. The linked captures stay linked for good (they cannot be reused). */
	@Transactional
	public TicketView cancel(long id, CancelRequest request, String actor) {
		List<FieldViolation> problems = new ArrayList<>();
		String reason = validateReason(request.reason(), problems);
		validateVersion(request.version(), problems);
		if (!problems.isEmpty()) {
			throw new RequestValidationException(problems);
		}
		WeighingTicket ticket = tickets.findById(id).orElseThrow(TicketService::notFound);
		if (ticket.getStatus() == TicketStatus.CANCELLED) {
			throw new ApiProblemException(HttpStatus.CONFLICT, "ticket-already-cancelled",
					"The ticket is already cancelled");
		}
		requireVersion(ticket, request.version());
		String previous = ticket.getStatus().name();
		ticket.cancel(clock.instant().truncatedTo(ChronoUnit.MICROS));
		flushTicket();
		audit.record(id, "CANCELLED", previous, TicketStatus.CANCELLED.name(), reason, actor);
		return detail(id);
	}

	private void flushTicket() {
		try {
			tickets.flush();
		}
		catch (ObjectOptimisticLockingFailureException ex) {
			throw versionConflict();
		}
		catch (DataIntegrityViolationException ex) {
			if ("ux_open_ticket".equals(SqlErrors.constraint(ex))) {
				throw openTicketExists();
			}
			throw ex;
		}
	}

	private static void requireVersion(WeighingTicket ticket, Long version) {
		if (ticket.getVersion() != version) {
			throw versionConflict();
		}
	}

	private static ApiProblemException versionConflict() {
		return new ApiProblemException(HttpStatus.CONFLICT, "ticket-version-conflict",
				"The ticket was changed by someone else; reload it and try again");
	}

	private static ApiProblemException openTicketExists() {
		return new ApiProblemException(HttpStatus.CONFLICT, "vehicle-open-ticket-exists",
				"Another open ticket already exists for this vehicle");
	}

	private static ApiProblemException notFound() {
		return new ApiProblemException(HttpStatus.NOT_FOUND, "not-found", "No ticket with this id");
	}

	private static void validateVersion(Long version, List<FieldViolation> problems) {
		if (version == null || version < 0) {
			problems.add(new FieldViolation("version", "is required and must not be negative"));
		}
	}

	private static String validateReason(String raw, List<FieldViolation> problems) {
		String reason = raw == null ? "" : raw.strip();
		if (reason.isEmpty()) {
			problems.add(new FieldViolation("reason", "is required"));
		}
		else if (reason.length() > MAX_REASON_LENGTH) {
			problems.add(new FieldViolation("reason", "must be at most " + MAX_REASON_LENGTH + " characters"));
		}
		else if (reason.chars().anyMatch(Character::isISOControl)) {
			problems.add(new FieldViolation("reason", "must not contain control characters"));
		}
		return reason;
	}

}
