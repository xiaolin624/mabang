package com.mabang.identity;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mabang.audit.AuditService;
import com.mabang.common.ApiError;
import com.mabang.common.ApiException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Set;

/**
 * 解析演示操作人标识请求头（X-Demo-Operator），由服务端查询操作人并得出角色。
 * 客户端传入的任何角色字符串都不参与判断。
 * <p>
 * 授权守卫：非只读角色才能执行写方法（POST/PUT/PATCH/DELETE）。老板与店铺为只读角色，
 * 任何写请求在路由前被拒绝（403），并以服务端策略来源记入审计事件。
 * 健康检查与操作人列表是公开读取入口。
 */
@Component
public class OperatorContextFilter extends OncePerRequestFilter {

    public static final String OPERATOR_HEADER = "X-Demo-Operator";

    private static final Set<String> PUBLIC_API_PATHS = Set.of("/api/health", "/api/operators");
    private static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS");

    private final OperatorRepository operatorRepository;
    private final ObjectMapper objectMapper;
    private final AuditService auditService;

    public OperatorContextFilter(OperatorRepository operatorRepository, ObjectMapper objectMapper,
                                 AuditService auditService) {
        this.operatorRepository = operatorRepository;
        this.objectMapper = objectMapper;
        this.auditService = auditService;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String path = request.getRequestURI();
        if (!path.startsWith("/api/") || PUBLIC_API_PATHS.contains(path)) {
            chain.doFilter(request, response);
            return;
        }

        String operatorId = request.getHeader(OPERATOR_HEADER);
        if (operatorId == null || operatorId.isBlank()) {
            writeError(request, response, ApiException.unauthorized("OPERATOR_REQUIRED",
                    "请求缺少演示操作人标识，请通过请求头 X-Demo-Operator 提供当前演示操作人。"));
            return;
        }
        operatorId = operatorId.trim();
        DemoOperator operator = operatorRepository.findById(operatorId).orElse(null);
        if (operator == null) {
            writeError(request, response, ApiException.unauthorized("UNKNOWN_OPERATOR",
                    "未知的演示操作人标识：" + operatorId + "，请从演示操作人列表中选择。"));
            return;
        }

        OperatorContext context = new OperatorContext(operator);
        request.setAttribute(OperatorContext.REQUEST_ATTRIBUTE, context);

        String method = request.getMethod();
        if (!SAFE_METHODS.contains(method) && operator.readOnly()) {
            auditService.recordPermissionDeniedWrite(context, method, path);
            writeError(request, response, ApiException.forbidden(
                    "当前演示身份「" + operator.name() + "（" + operator.role().getLabel() + "）」为只读角色，不能执行写操作。"));
            return;
        }
        chain.doFilter(request, response);
    }

    private void writeError(HttpServletRequest request, HttpServletResponse response, ApiException exception)
            throws IOException {
        response.setStatus(exception.getStatus().value());
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        objectMapper.writeValue(response.getWriter(), ApiError.of(exception, request.getRequestURI()));
    }
}
