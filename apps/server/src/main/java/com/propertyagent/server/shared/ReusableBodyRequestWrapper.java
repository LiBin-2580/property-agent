package com.propertyagent.server.shared;

import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/**
 * 可重复读取 body 的请求包装器（P002 预告、P006-M4-2 正式落地）。
 *
 * <p>构造时读取原始输入流全部字节并缓存；后续每次调用 {@link #getInputStream()} 或
 * {@link #getReader()} 均从缓存创建新的流，确保 HmacServiceAuthFilter 验签读 body
 * 后 controller 仍可正常读取。</p>
 *
 * <p>GET 等无 body 请求不受影响（缓存为空字节数组）。</p>
 */
public class ReusableBodyRequestWrapper extends HttpServletRequestWrapper {

    private final byte[] cachedBody;

    /**
     * 构造包装器，读取原始请求体并缓存。
     *
     * @param request 原始请求
     * @throws IOException 读取输入流失败
     */
    public ReusableBodyRequestWrapper(HttpServletRequest request) throws IOException {
        super(request);
        this.cachedBody = request.getInputStream().readAllBytes();
    }

    @Override
    public ServletInputStream getInputStream() {
        return new CachedServletInputStream(cachedBody);
    }

    @Override
    public BufferedReader getReader() {
        return new BufferedReader(new InputStreamReader(
                new ByteArrayInputStream(cachedBody), StandardCharsets.UTF_8));
    }

    /**
     * 获取缓存的 body 字节数组（供外部直接读取，如验签）。
     */
    public byte[] getCachedBody() {
        return cachedBody;
    }

    /**
     * 基于缓存字节数组的 ServletInputStream 实现。
     */
    private static class CachedServletInputStream extends ServletInputStream {

        private final ByteArrayInputStream inputStream;

        CachedServletInputStream(byte[] data) {
            this.inputStream = new ByteArrayInputStream(data);
        }

        @Override
        public boolean isFinished() {
            return inputStream.available() == 0;
        }

        @Override
        public boolean isReady() {
            return true;
        }

        @Override
        public void setReadListener(ReadListener listener) {
            throw new UnsupportedOperationException("异步读取不支持");
        }

        @Override
        public int read() {
            return inputStream.read();
        }
    }
}
