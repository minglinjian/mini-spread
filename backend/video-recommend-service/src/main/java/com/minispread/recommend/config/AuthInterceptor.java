package com.minispread.recommend.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

/**
 * 小程序端鉴权拦截器（拦截 /api/video/**）
 * 校验 Authorization: Bearer <token>，解析身份注入 request attribute
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AuthInterceptor implements HandlerInterceptor {

    /** request attribute: 身份类型 user|visitor */
    public static final String ATTR_TYPE = "authType";

    /** request attribute: userId（visitor 模式为 null） */
    public static final String ATTR_USER_ID = "authUserId";

    /** request attribute: visitorId（user 模式为 null） */
    public static final String ATTR_VISITOR_ID = "authVisitorId";

    private final JwtUtil jwtUtil;

    @Override
    public boolean preHandle(HttpServletRequest request,
                             HttpServletResponse response,
                             Object handler) throws Exception {
        String authHeader = request.getHeader("Authorization");
        if (authHeader == null || !authHeader.startsWith("Bearer ")) {
            log.warn("缺少或无效的 Authorization header: {}", request.getRequestURI());
            return reject(response, "未登录或Token缺失");
        }

        AuthIdentity identity = jwtUtil.parse(authHeader.substring(7));
        if (identity == null) {
            log.warn("Token 校验失败: {}", request.getRequestURI());
            return reject(response, "Token无效或已过期");
        }

        request.setAttribute(ATTR_TYPE, identity.getType());
        request.setAttribute(ATTR_USER_ID, identity.getUserId());
        request.setAttribute(ATTR_VISITOR_ID, identity.getVisitorId());
        return true;
    }

    /** 401 响应（与 admin 端一致: HTTP 401 + JSON body） */
    private boolean reject(HttpServletResponse response, String message) throws Exception {
        response.setContentType("application/json;charset=UTF-8");
        response.setStatus(HttpStatus.UNAUTHORIZED.value());
        response.getWriter().write("{\"code\":401,\"message\":\"" + message + "\"}");
        return false;
    }
}
