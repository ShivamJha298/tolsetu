package com.tolsetu.server.capture;

import java.net.URI;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.tolsetu.server.common.PagedResponse;
import com.tolsetu.server.security.EdgePrincipal;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

@RestController
@RequestMapping("/api/v1/captures")
class CaptureController {

	private final CaptureIngestionService ingestion;

	private final CaptureQueryService queries;

	CaptureController(CaptureIngestionService ingestion, CaptureQueryService queries) {
		this.ingestion = ingestion;
		this.queries = queries;
	}

	/** Edge device only (API key). 201 new, 200 same content again, 409 same event id with other content. */
	@PostMapping
	ResponseEntity<CaptureResponse> ingest(@AuthenticationPrincipal EdgePrincipal edge,
			@RequestBody CaptureRequest request) {
		CaptureIngestionService.Result result = ingestion.ingest(edge.weighbridgeId(), request);
		CaptureResponse body = new CaptureResponse(result.eventId(), result.receivedAt());
		if (result.outcome() == CaptureIngestionService.Outcome.CREATED) {
			return ResponseEntity.created(URI.create("/api/v1/captures/" + result.eventId())).body(body);
		}
		return ResponseEntity.status(HttpStatus.OK).body(body);
	}

	@GetMapping("/{eventId}")
	CaptureView get(@PathVariable UUID eventId) {
		return queries.get(eventId);
	}

	/** {@code linked=false} lists the captures that still wait for a plate confirmation. */
	@GetMapping
	PagedResponse<CaptureView> list(@RequestParam(required = false) Boolean linked,
			@RequestParam(defaultValue = "0") @Min(0) int page,
			@RequestParam(defaultValue = "50") @Min(1) @Max(CaptureQueryService.MAX_PAGE_SIZE) int size) {
		return PagedResponse.of(queries.list(linked, page, size));
	}

}
