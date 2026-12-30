package com.myfirstproject.backend.config;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

import com.myfirstproject.backend.common.ApiException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 全局 JSON 请求体预算（harden-backend-for-public-launch R4，体检 H-3）。
 *
 * <p>作用域仅 {@code /api/v1/**} 的 POST/PUT/PATCH/DELETE 且 Content-Type 为 {@code application/json*}：
 * multipart 上传有容器 11/12MB + 业务 10MB 的自有判据，GET/DELETE 无体，都不进本闸。
 *
 * <p>两段判定闭合了 {@code PAYLOAD_TOO_LARGE} 既有实现只挡 Content-Length 的 chunked 缺口：
 * 有 CL 直接快速路 413；无 CL（分块传输）用计数流在越界那一读就中止，不把整包读进内存。
 * 超限异常是 {@link ApiException}（413 同码），由 GlobalExceptionHandler 输出标准封套；
 * 若异常先逃到本过滤器（非 DispatcherServlet 派发），就地写同形封套兜底。
 *
 * <p>注册在安全链内 {@code JwtAuthFilter} 之后（见 SecurityConfig#securityFilterChain）：
 * 401 AUTH_REQUIRED 与 429 RATE_LIMITED 仍先于 413（todo/spots 已归档判定序零漂移），
 * 而 413 仍先于控制器、JSON 解析与 Argon2——匿名超限注册/登录体零落库、零散列开销。
 * Cookie 拒收仍由最前的 CredentialPolicyFilter（-150）负责。
 */
public class MaxBodyFilter extends OncePerRequestFilter {

    /** 64KB：与 AdminGateInterceptor / TodoController 既有闸同值；文章 8000 码点 ≈24KB UTF-8，裕量 ≥2.6×。 */
    static final int MAX_JSON_BYTES = 65_536;

    private static final String API_PREFIX = "/api/v1";

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        if (!path.startsWith(API_PREFIX)) {
            return true;
        }
        if (!isWriteMethod(request.getMethod())) {
            return true;
        }
        String contentType = request.getContentType();
        return contentType == null
                || !contentType.toLowerCase(Locale.ROOT).startsWith("application/json");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (request.getContentLengthLong() > MAX_JSON_BYTES) {
            tooLarge(response);
            return;
        }
        try {
            chain.doFilter(new LimitingRequest(request), response);
        } catch (BodyTooLargeException ex) {
            tooLarge(response);
        }
    }

    private static boolean isWriteMethod(String method) {
        return switch (method.toUpperCase(Locale.ROOT)) {
            case "POST", "PUT", "PATCH", "DELETE" -> true;
            default -> false;
        };
    }

    /** 兜底直写（GlobalExceptionHandler 通常已先把它转成同形 413 封套）。 */
    private static void tooLarge(HttpServletResponse response) throws IOException {
        response.setStatus(HttpStatus.PAYLOAD_TOO_LARGE.value());
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write("{\"code\":\"PAYLOAD_TOO_LARGE\",\"message\":\"Request body exceeds 64 KB.\"}");
    }

    /** 413 契约码复用既有 {@code PAYLOAD_TOO_LARGE}，不新增错误码。 */
    static final class BodyTooLargeException extends ApiException {
        private static final long serialVersionUID = 1L;

        BodyTooLargeException() {
            super(HttpStatus.PAYLOAD_TOO_LARGE, "PAYLOAD_TOO_LARGE", "Request body exceeds 64 KB.");
        }
    }

    private static final class LimitingRequest extends HttpServletRequestWrapper {

        LimitingRequest(HttpServletRequest request) {
            super(request);
        }

        @Override
        public ServletInputStream getInputStream() throws IOException {
            return new CountingServletInputStream(super.getInputStream());
        }

        @Override
        public BufferedReader getReader() throws IOException {
            String encoding = getCharacterEncoding();
            Charset charset = encoding == null || encoding.isBlank()
                    ? StandardCharsets.UTF_8 : Charset.forName(encoding);
            return new BufferedReader(new InputStreamReader(getInputStream(), charset));
        }
    }

    /** 流式计数：越过预算的那一读就抛，不再向应用交出一个字节。 */
    private static final class CountingServletInputStream extends ServletInputStream {

        private final ServletInputStream delegate;
        private long count;
        private boolean finished;

        CountingServletInputStream(ServletInputStream delegate) {
            this.delegate = delegate;
        }

        @Override
        public int read() throws IOException {
            int b = delegate.read();
            if (b < 0) {
                finished = true;
                return -1;
            }
            count++;
            if (count > MAX_JSON_BYTES) {
                throw new BodyTooLargeException();
            }
            return b;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            int n = delegate.read(b, off, len);
            if (n < 0) {
                finished = true;
                return -1;
            }
            count += n;
            if (count > MAX_JSON_BYTES) {
                throw new BodyTooLargeException();
            }
            return n;
        }

        @Override
        public long skip(long n) throws IOException {
            long skipped = delegate.skip(n);
            count += skipped;
            if (count > MAX_JSON_BYTES) {
                throw new BodyTooLargeException();
            }
            return skipped;
        }

        @Override
        public boolean isFinished() {
            return finished || delegate.isFinished();
        }

        @Override
        public boolean isReady() {
            return delegate.isReady();
        }

        @Override
        public void setReadListener(ReadListener readListener) {
            throw new UnsupportedOperationException("Synchronous body limit only");
        }
    }
}
