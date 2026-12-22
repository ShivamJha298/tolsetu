package com.tolsetu.server.capture;

import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.tolsetu.server.common.ApiProblemException;

@Service
@Transactional(readOnly = true)
public class CaptureQueryService {

	public static final int MAX_PAGE_SIZE = 100;

	private final WeightCaptureRepository captures;

	CaptureQueryService(WeightCaptureRepository captures) {
		this.captures = captures;
	}

	public CaptureView get(UUID eventId) {
		return captures.findViewById(eventId)
			.orElseThrow(() -> new ApiProblemException(HttpStatus.NOT_FOUND, "not-found", "No capture with this eventId"));
	}

	/** @param linked null for all captures, true for confirmed ones, false for captures waiting to be confirmed */
	public Page<CaptureView> list(Boolean linked, int page, int size) {
		PageRequest pageable = PageRequest.of(page, size);
		if (linked == null) {
			return captures.findAllViews(pageable);
		}
		return linked ? captures.findLinkedViews(pageable) : captures.findUnlinkedViews(pageable);
	}

}
