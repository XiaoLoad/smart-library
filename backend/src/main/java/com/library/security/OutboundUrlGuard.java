package com.library.security;

import com.library.common.exception.BusinessException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Locale;

/**
 * 出站 URL 安全校验（SSRF 防护）。
 * <p>
 * 管理员配置的 AI / ASR 接口地址会由服务端发起请求，属于典型的 SSRF 入口。校验规则：
 * <ol>
 *   <li>只允许 http/https；</li>
 *   <li>配置了 {@code app.outbound.allowed-hosts} 时，域名必须命中白名单（支持子域）；</li>
 *   <li>默认禁止指向回环、私网、链路本地（含云元数据 169.254.169.254）、保留地址的域名/IP；</li>
 *   <li>本地自建模型（如 Ollama）可显式开启 {@code app.outbound.allow-private}。</li>
 * </ol>
 * 说明：本校验在请求前解析域名并检查全部解析结果，可挡住常见 SSRF；
 * 若需彻底防御 DNS rebinding，生产应配合固定出站代理或网络层出口白名单。
 */
@Component
public class OutboundUrlGuard {

    @Value("${app.outbound.allowed-hosts:}")
    private String allowedHosts;

    @Value("${app.outbound.allow-private:false}")
    private boolean allowPrivate;

    /**
     * 校验出站地址，非法时抛 400。
     *
     * @param url   待请求的地址
     * @param scene 场景名（用于错误提示，如「AI 渠道接口」）
     */
    public void validate(String url, String scene) {
        if (url == null || url.isBlank()) {
            throw new BusinessException(400, scene + "地址不能为空");
        }
        URI uri;
        try {
            uri = URI.create(url.trim());
        } catch (IllegalArgumentException e) {
            throw new BusinessException(400, scene + "地址格式不正确");
        }
        String scheme = uri.getScheme();
        if (scheme == null || !("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme))) {
            throw new BusinessException(400, scene + "仅支持 http/https 地址");
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            throw new BusinessException(400, scene + "地址缺少主机名");
        }
        if (!hostAllowed(host)) {
            throw new BusinessException(400, scene + "域名不在白名单内：" + host);
        }
        if (allowPrivate) {
            return;
        }
        InetAddress[] addresses;
        try {
            addresses = InetAddress.getAllByName(host);
        } catch (UnknownHostException e) {
            throw new BusinessException(400, scene + "域名无法解析：" + host);
        }
        for (InetAddress address : addresses) {
            if (isPrivate(address)) {
                throw new BusinessException(400, scene + "不允许访问内网/本机地址：" + host);
            }
        }
    }

    private boolean hostAllowed(String host) {
        if (allowedHosts == null || allowedHosts.isBlank()) {
            return true;
        }
        String target = host.toLowerCase(Locale.ROOT);
        for (String raw : allowedHosts.split(",")) {
            String entry = raw.trim().toLowerCase(Locale.ROOT);
            if (entry.isEmpty()) {
                continue;
            }
            if ("*".equals(entry) || target.equals(entry) || target.endsWith("." + entry)) {
                return true;
            }
        }
        return false;
    }

    private boolean isPrivate(InetAddress address) {
        if (address.isAnyLocalAddress() || address.isLoopbackAddress()
                || address.isLinkLocalAddress() || address.isSiteLocalAddress()
                || address.isMulticastAddress()) {
            return true;
        }
        byte[] b = address.getAddress();
        if (b.length == 4) {
            int first = b[0] & 0xFF;
            int second = b[1] & 0xFF;
            if (first == 0) {
                return true;                                                    // 0.0.0.0/8
            }
            if (first == 100 && second >= 64 && second <= 127) {
                return true;                                                    // 100.64.0.0/10 CGNAT
            }
            if (first == 192 && second == 0 && (b[2] & 0xFF) == 0) {
                return true;                                                    // 192.0.0.0/24
            }
            if (first == 198 && (second == 18 || second == 19)) {
                return true;                                                    // 198.18.0.0/15
            }
            return first >= 240;                                                // 240.0.0.0/4 保留
        }
        if (b.length == 16) {
            return (b[0] & 0xFE) == 0xFC;                                       // fc00::/7 唯一本地
        }
        return false;
    }
}
