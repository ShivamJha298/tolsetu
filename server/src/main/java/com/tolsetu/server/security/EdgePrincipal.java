package com.tolsetu.server.security;

/** The authenticated edge device. Carries no key material, so it is safe to log. */
public record EdgePrincipal(long weighbridgeId, String label) {
}
