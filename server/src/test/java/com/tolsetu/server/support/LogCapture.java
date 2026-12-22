package com.tolsetu.server.support;

import java.util.stream.Collectors;

import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.core.read.ListAppender;

/** Captures everything logged (root level raised to DEBUG) so a test can assert what must, or must not, appear. */
public final class LogCapture implements AutoCloseable {

	private final ListAppender<ILoggingEvent> appender = new ListAppender<>();

	private final Logger root = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);

	private final Level previousLevel = root.getLevel();

	public LogCapture() {
		root.setLevel(Level.DEBUG);
		appender.start();
		root.addAppender(appender);
	}

	/** Every captured event as text, including exception messages and stack traces. */
	public String text() {
		return appender.list.stream().map(LogCapture::render).collect(Collectors.joining("\n"));
	}

	public boolean contains(String fragment) {
		return text().contains(fragment);
	}

	public long countOf(String fragment) {
		return appender.list.stream().filter(e -> render(e).contains(fragment)).count();
	}

	private static String render(ILoggingEvent event) {
		StringBuilder sb = new StringBuilder(event.getLevel() + " " + event.getLoggerName() + " "
				+ event.getFormattedMessage());
		for (IThrowableProxy t = event.getThrowableProxy(); t != null; t = t.getCause()) {
			sb.append(" | ").append(t.getClassName()).append(": ").append(t.getMessage());
		}
		return sb.toString();
	}

	@Override
	public void close() {
		root.detachAppender(appender);
		appender.stop();
		root.setLevel(previousLevel);
	}

}
