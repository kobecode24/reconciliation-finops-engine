package com.finops.common.tenant;

import java.util.concurrent.Callable;

/**
 * The tenant the current thread works for. Set by {@link TenantFilter} for HTTP requests, and
 * with {@link #call} or {@link #run} by Kafka listeners, Temporal activities and schedulers,
 * which have no logged-in user.
 */
public final class TenantContext {

    private static final ThreadLocal<String> CURRENT = new ThreadLocal<>();

    private TenantContext() {
    }

    /** @return the tenant, or null outside of any tenant */
    public static String get() {
        return CURRENT.get();
    }

    public static String require() {
        String tenant = CURRENT.get();
        if (tenant == null) {
            throw new IllegalStateException("No tenant in this context");
        }
        return tenant;
    }

    public static <T> T call(String tenant, Callable<T> work) {
        if (!TenantClaim.isValid(tenant)) {
            throw new IllegalArgumentException("Invalid tenant: " + tenant);
        }
        String previous = CURRENT.get();
        CURRENT.set(tenant);
        try {
            return work.call();
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        } finally {
            if (previous == null) {
                CURRENT.remove();
            } else {
                CURRENT.set(previous);
            }
        }
    }

    public static void run(String tenant, Runnable work) {
        call(tenant, () -> {
            work.run();
            return null;
        });
    }
}
