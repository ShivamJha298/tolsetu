package com.tolsetu.server.common;

import java.io.IOException;

import org.springframework.http.HttpStatus;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.json.JsonMapper;

/**
 * Caps the request body on {@code /api/v1/**}. A declared Content-Length over the cap is refused at once with 413;
 * a body without one (chunked) is counted as it is read and fails with {@link BodyTooLargeException}, which the
 * exception handler turns into the same 413. Runs before Spring Security, so it also protects unauthenticated calls.
 */
public class BodySizeLimitFilter extends OncePerRequestFilter {

	private final long limitBytes;

	private final JsonMapper mapper;

	public BodySizeLimitFilter(long limitBytes, JsonMapper mapper) {
		this.limitBytes = limitBytes;
		this.mapper = mapper;
	}

	@Override
	protected boolean shouldNotFilter(HttpServletRequest request) {
		return !request.getRequestURI().startsWith("/api/v1/");
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		long declared = request.getContentLengthLong();
		if (declared > limitBytes) {
			reject(request, response);
			return;
		}
		chain.doFilter(new CountingRequest(request, limitBytes), response);
	}

	private void reject(HttpServletRequest request, HttpServletResponse response) throws IOException {
		Problems.write(mapper, request, response, Problems.of(HttpStatus.CONTENT_TOO_LARGE, "payload-too-large",
				Problems.titleOf(HttpStatus.CONTENT_TOO_LARGE), "The request body must not exceed " + limitBytes + " bytes"));
	}

	private static final class CountingRequest extends HttpServletRequestWrapper {

		private final long limit;

		private ServletInputStream stream;

		CountingRequest(HttpServletRequest request, long limit) {
			super(request);
			this.limit = limit;
		}

		@Override
		public ServletInputStream getInputStream() throws IOException {
			if (stream == null) {
				stream = new CountingStream(super.getInputStream(), limit);
			}
			return stream;
		}

	}

	private static final class CountingStream extends ServletInputStream {

		private final ServletInputStream delegate;

		private final long limit;

		private long count;

		CountingStream(ServletInputStream delegate, long limit) {
			this.delegate = delegate;
			this.limit = limit;
		}

		private void add(long n) throws IOException {
			if (n > 0) {
				count += n;
				if (count > limit) {
					throw new BodyTooLargeException(limit);
				}
			}
		}

		@Override
		public int read() throws IOException {
			int b = delegate.read();
			if (b >= 0) {
				add(1);
			}
			return b;
		}

		@Override
		public int read(byte[] buffer, int off, int len) throws IOException {
			int n = delegate.read(buffer, off, len);
			add(n);
			return n;
		}

		@Override
		public boolean isFinished() {
			return delegate.isFinished();
		}

		@Override
		public boolean isReady() {
			return delegate.isReady();
		}

		@Override
		public void setReadListener(ReadListener listener) {
			delegate.setReadListener(listener);
		}

	}

}
