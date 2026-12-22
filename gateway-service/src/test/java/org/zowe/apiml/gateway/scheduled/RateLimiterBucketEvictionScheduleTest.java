/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.gateway.scheduled;

import io.github.bucket4j.TimeMeter;
import org.junit.jupiter.api.Test;
import org.springframework.aop.support.AopUtils;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.support.PropertySourcesPlaceholderConfigurer;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.core.type.classreading.CachingMetadataReaderFactory;
import org.springframework.core.type.classreading.MetadataReader;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.test.util.ReflectionTestUtils;
import org.zowe.apiml.gateway.filters.IdleBucketEviction;
import org.zowe.apiml.gateway.filters.InMemoryRateLimiter;

import java.io.IOException;
import java.lang.reflect.Method;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Scheduling expectations of the idle-bucket eviction (#5113).
 * <p>
 * The cleanup must run while {@code apiml.gateway.registry.enabled} is false (the default), which
 * rules out relying on the conditional {@link GatewayScanJob}, and the scheduled tick must not
 * keep the application context alive on shutdown.
 * <p>
 * The scheduled component is discovered from the gateway components that declare a
 * {@link Scheduled} method, so its class name stays free; the context registers whatever it
 * discovers together with the {@link InMemoryRateLimiter} it is expected to drive.
 */
class RateLimiterBucketEvictionScheduleTest {

    private static final String GATEWAY_PACKAGE = "org.zowe.apiml.gateway";
    private static final String REGISTRY_ENABLED_PROPERTY = "apiml.gateway.registry.enabled";
    private static final String SERVICE = "evictionTest";
    private static final String CALLER = "caller";

    @Configuration
    @EnableScheduling
    static class Scheduling {

        @Bean
        static PropertySourcesPlaceholderConfigurer propertySourcesPlaceholderConfigurer() {
            return new PropertySourcesPlaceholderConfigurer();
        }

    }

    @Test
    void givenRegistryDisabled_whenTheScheduledTickRuns_thenAnIdleBucketIsReclaimedAndTheContextStopsPromptly() throws ReflectiveOperationException {
        ManualTimeMeter timeMeter = new ManualTimeMeter();
        InMemoryRateLimiter rateLimiter = new InMemoryRateLimiter();
        ReflectionTestUtils.setField(rateLimiter, "capacity", 5);
        ReflectionTestUtils.setField(rateLimiter, "tokens", 5);
        ReflectionTestUtils.setField(rateLimiter, "refillDuration", 1);
        ReflectionTestUtils.setField(rateLimiter, "timeMeter", timeMeter);
        rateLimiter.configure(SERVICE, 5, 5, 1);
        assertTrue(rateLimiter.isAllowed(SERVICE, CALLER).block().isAllowed());

        Map<String, Object> properties = new HashMap<>();
        properties.put(REGISTRY_ENABLED_PROPERTY, "false");
        List<Class<?>> scheduledComponents = scheduledComponents();
        assertFalse(scheduledComponents.isEmpty(), "No @Component with a @Scheduled method found in " + GATEWAY_PACKAGE);

        long shutdownMillis;
        AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
        try {
            context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("test", properties));
            context.register(Scheduling.class);
            context.registerBean(InMemoryRateLimiter.class, () -> rateLimiter);
            scheduledComponents.forEach(context::register);
            context.refresh();

            Map<String, Object> scheduledBeans = scheduledBeans(context);
            assertFalse(scheduledBeans.isEmpty(), "No @Scheduled bean is active with " + REGISTRY_ENABLED_PROPERTY
                + "=false; the discovered scheduled components " + scheduledComponents + " are conditional on the registry");

            timeMeter.advance(Duration.ofMinutes(61));
            for (Object bean : scheduledBeans.values()) {
                for (Method method : scheduledMethods(AopUtils.getTargetClass(bean))) {
                    method.setAccessible(true);
                    method.invoke(bean);
                }
            }

            assertEquals(0, IdleBucketEviction.evictIdleBuckets(rateLimiter),
                "The scheduled tick reclaims the idle bucket; nothing eligible is left for the next pass");
            assertTrue(rateLimiter.isAllowed(SERVICE, CALLER).block().isAllowed(), "The caller receives a new bucket");

            long shutdownStart = System.nanoTime();
            context.close();
            shutdownMillis = Duration.ofNanos(System.nanoTime() - shutdownStart).toMillis();
        } finally {
            if (context.isActive()) {
                context.close();
            }
        }

        assertTrue(shutdownMillis < 5000, "Stopping the context must not wait for the next cleanup tick (" + shutdownMillis + " ms)");
    }

    private static Map<String, Object> scheduledBeans(AnnotationConfigApplicationContext context) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (String name : context.getBeanDefinitionNames()) {
            Object bean = context.getBean(name);
            if ((bean != null) && (scheduledMethods(AopUtils.getTargetClass(bean)).length > 0)) {
                result.put(name, bean);
            }
        }
        return result;
    }

    private static List<Class<?>> scheduledComponents() {
        Map<String, Class<?>> result = new LinkedHashMap<>();
        PathMatchingResourcePatternResolver resolver = new PathMatchingResourcePatternResolver();
        CachingMetadataReaderFactory readers = new CachingMetadataReaderFactory(resolver);
        try {
            for (Resource resource : resolver.getResources("classpath*:" + GATEWAY_PACKAGE.replace('.', '/') + "/**/*.class")) {
                MetadataReader reader = readers.getMetadataReader(resource);
                if (!reader.getAnnotationMetadata().isAnnotated(Component.class.getName())) {
                    continue;
                }
                Class<?> candidate = loadClass(reader.getClassMetadata().getClassName());
                if (scheduledMethods(candidate).length > 0) {
                    result.put(reader.getClassMetadata().getClassName(), candidate);
                }
            }
        } catch (IOException e) {
            throw new AssertionError("Cannot scan the classes of " + GATEWAY_PACKAGE, e);
        }
        return new ArrayList<>(result.values());
    }

    private static Method[] scheduledMethods(Class<?> type) {
        return Arrays.stream(type.getDeclaredMethods())
            .filter(method -> method.isAnnotationPresent(Scheduled.class))
            .toArray(Method[]::new);
    }

    private static Class<?> loadClass(String name) {
        try {
            return Class.forName(name);
        } catch (ClassNotFoundException e) {
            throw new AssertionError("Cannot load " + name, e);
        }
    }

    private static final class ManualTimeMeter implements TimeMeter {

        private long nanos;

        @Override
        public long currentTimeNanos() {
            return nanos;
        }

        @Override
        public boolean isWallClockBased() {
            return false;
        }

        private void advance(Duration duration) {
            nanos += duration.toNanos();
        }

    }

}
