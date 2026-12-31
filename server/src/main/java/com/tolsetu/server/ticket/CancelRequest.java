package com.tolsetu.server.ticket;

public record CancelRequest(String reason, Long version) {
}
