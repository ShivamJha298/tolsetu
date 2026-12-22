package com.tolsetu.server.common;

import java.util.List;

import org.springframework.data.domain.Page;

/** A stable JSON shape for pages (Spring Data's own page types are not a public contract). */
public record PagedResponse<T>(List<T> items, int page, int size, long totalElements, int totalPages) {

	public static <T> PagedResponse<T> of(Page<T> page) {
		return new PagedResponse<>(page.getContent(), page.getNumber(), page.getSize(), page.getTotalElements(),
				page.getTotalPages());
	}

}
