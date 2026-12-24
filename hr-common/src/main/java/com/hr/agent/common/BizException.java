package com.hr.agent.common;

/**
 * 业务异常：领域层与应用层统一抛出，由触发层转换为 HTTP 状态码与 SSE error 事件。
 */
public class BizException extends RuntimeException {

    private final int code;

    public BizException(int code, String message) {
        super(message);
        this.code = code;
    }

    public BizException(int code, String message, Throwable cause) {
        super(message, cause);
        this.code = code;
    }

    public int code() {
        return code;
    }

    public static BizException notFound(String message) {
        return new BizException(404, message);
    }

    public static BizException badRequest(String message) {
        return new BizException(400, message);
    }

    public static BizException forbidden(String message) {
        return new BizException(403, message);
    }

    public static BizException conflict(String message) {
        return new BizException(409, message);
    }
}
