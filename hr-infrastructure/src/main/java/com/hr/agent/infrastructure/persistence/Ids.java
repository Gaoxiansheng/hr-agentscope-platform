package com.hr.agent.infrastructure.persistence;

import java.util.UUID;

public final class Ids {
    private Ids() {}
    public static String next(String prefix) {
        return prefix + UUID.randomUUID().toString().replace("-", "").substring(0, 16).toUpperCase();
    }
    public static String uuid() {
        return UUID.randomUUID().toString().replace("-", "");
    }
}
