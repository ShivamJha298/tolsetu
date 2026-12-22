package com.tolsetu.server.common;

import java.io.IOException;

/** Thrown from the request stream when a body exceeds the cap (chunked bodies have no Content-Length to check). */
public class BodyTooLargeException extends IOException {

	public BodyTooLargeException(long limit) {
		super("Request body exceeds " + limit + " bytes");
	}

}
