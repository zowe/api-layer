/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.util;

import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.AppenderBase;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;

public class TestLogger extends AppenderBase<ILoggingEvent> implements Recorder<ILoggingEvent> {

    private static AtomicReference<TestLogger> lastInstance = new AtomicReference<>();

    /**
     * Recording state is static on purpose. Spring Boot re-initialises the logging system when a test context
     * starts, which makes Logback instantiate a second appender of this class; per-instance state would leave that
     * new appender with a stale copy of the flag and silently drop every event logged from then on.
     */
    private static final List<ILoggingEvent> records = new CopyOnWriteArrayList<>();
    private static volatile boolean listening;

    public TestLogger() {
        lastInstance.set(this);
    }

    @Override
    protected synchronized void append(ILoggingEvent eventObject) {
        if (listening) {
            records.add(eventObject);
        }
    }

    public static Recorder<ILoggingEvent> getHandler() {
        var current = lastInstance.get();
        if (current == null) {
            current = new TestLogger();
        }
        return current;
    }

    @Override
    public void startRecording() {
        listening = true;
    }

    @Override
    public synchronized void stopRecording() {
        records.clear();
        listening = false;
    }

    @Override
    public synchronized Optional<ILoggingEvent> findFirst(Predicate<ILoggingEvent> filter) {
        return records.stream().filter(filter).findFirst();
    }

    @Override
    public synchronized Optional<ILoggingEvent> findFirst(String messageInfix) {
        return records.stream().filter(x -> x.getMessage().contains(messageInfix)).findFirst();
    }

    @Override
    public synchronized List<ILoggingEvent> find(Predicate<ILoggingEvent> filter) {
        return records.stream().filter(filter).toList();
    }

    @Override
    public synchronized List<ILoggingEvent> find(String messageInfix) {
        return records.stream().filter(x -> x.getMessage().contains(messageInfix)).toList();
    }

}

