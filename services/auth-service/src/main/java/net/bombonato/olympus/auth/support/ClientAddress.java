package net.bombonato.olympus.auth.support;

import jakarta.servlet.http.HttpServletRequest;

public final class ClientAddress {

    private ClientAddress() {
    }

    /**
     * Endereço do cliente usado no limite de tentativas de login e na auditoria.
     *
     * <p>Não lê o header {@code X-Forwarded-For} diretamente: o valor vem do cliente e poderia ser trocado a cada
     * tentativa para burlar o limite. Com {@code server.forward-headers-strategy=native} (application.yml), o Tomcat
     * ({@code RemoteIpValve}) substitui {@code getRemoteAddr()} pelo IP real somente quando o salto anterior é um
     * proxy interno confiável (faixas privadas, como a rede Docker). Um cliente que chega direto, ou que injeta o
     * header por fora do proxy, continua sendo identificado pelo próprio IP de conexão.
     */
    public static String ip(HttpServletRequest request) {
        return Texts.limit(request.getRemoteAddr(), 64);
    }

    public static String userAgent(HttpServletRequest request) {
        return Texts.limit(request.getHeader("User-Agent"), 512);
    }
}
