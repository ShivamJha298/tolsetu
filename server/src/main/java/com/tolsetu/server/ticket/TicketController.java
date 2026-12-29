package com.tolsetu.server.ticket;

import java.net.URI;
import java.time.LocalDate;
import java.util.UUID;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.tolsetu.server.common.PagedResponse;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

/**
 * Operator and admin endpoints for tickets. Confirm and correction are OPERATOR or ADMIN; cancel and the stale report
 * are ADMIN only (see SecurityConfig). No endpoint here can change a weight.
 */
@RestController
@RequestMapping("/api/v1")
class TicketController {

	private final ConfirmService confirmService;

	private final TicketService tickets;

	TicketController(ConfirmService confirmService, TicketService tickets) {
		this.confirmService = confirmService;
		this.tickets = tickets;
	}

	/** 201 when the capture was just linked, 200 when it was already confirmed for the same vehicle. */
	@PostMapping("/captures/{eventId}/confirm")
	ResponseEntity<TicketView> confirm(@PathVariable UUID eventId, @RequestBody ConfirmRequest request) {
		ConfirmService.Result result = confirmService.confirm(eventId, request);
		if (result.created()) {
			return ResponseEntity.created(URI.create("/api/v1/tickets/" + result.ticket().id())).body(result.ticket());
		}
		return ResponseEntity.status(HttpStatus.OK).body(result.ticket());
	}

	/** {@code from} and {@code to} are calendar days in Asia/Kolkata, both inclusive, matched on the opening time. */
	@GetMapping("/tickets")
	PagedResponse<TicketListItem> list(
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
			@RequestParam(required = false) String vehicle, @RequestParam(required = false) TicketStatus status,
			@RequestParam(required = false) String sort, @RequestParam(defaultValue = "0") @Min(0) int page,
			@RequestParam(defaultValue = "50") @Min(1) @Max(TicketService.MAX_PAGE_SIZE) int size) {
		return PagedResponse.of(tickets.list(from, to, vehicle, status, sort, page, size));
	}

	/** ADMIN. Report only: OPEN tickets older than {@code olderThan} (ISO-8601 duration). Cancels nothing. */
	@GetMapping("/tickets/stale")
	PagedResponse<TicketListItem> stale(@RequestParam(required = false) String olderThan,
			@RequestParam(defaultValue = "0") @Min(0) int page,
			@RequestParam(defaultValue = "50") @Min(1) @Max(TicketService.MAX_PAGE_SIZE) int size) {
		return PagedResponse.of(tickets.stale(olderThan, page, size));
	}

	@GetMapping("/tickets/{id}")
	TicketView get(@PathVariable long id) {
		return tickets.detail(id);
	}

	@PatchMapping("/tickets/{id}/vehicle")
	TicketView correctVehicle(@PathVariable long id, @RequestBody CorrectVehicleRequest request,
			Authentication authentication) {
		return tickets.correctVehicle(id, request, authentication.getName());
	}

	/** ADMIN. Cancelling consumes the linked captures for good; a wrong plate is fixed with the correction instead. */
	@PostMapping("/tickets/{id}/cancel")
	TicketView cancel(@PathVariable long id, @RequestBody CancelRequest request, Authentication authentication) {
		return tickets.cancel(id, request, authentication.getName());
	}

}
