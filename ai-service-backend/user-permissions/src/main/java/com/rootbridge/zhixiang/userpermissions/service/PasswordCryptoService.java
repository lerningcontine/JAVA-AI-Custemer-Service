package com.rootbridge.zhixiang.userpermissions.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import javax.crypto.Cipher;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.RSAPublicKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;

/**
 * 密码传输 RSA 加解密：
 *  - 前端使用公钥（GET /user_into/public-key）以 RSA/ECB/PKCS1Padding（JSEncrypt 默认）加密密码；
 *  - 后端使用私钥解密，private-key 未配置时启动生成临时密钥对（仅限开发，重启后公钥会变）。
 * 私钥只存在后端配置/环境变量 RSA_PRIVATE_KEY 中，不入库、不下发前端。
 */
@Service
public class PasswordCryptoService {

    private static final Logger log = LoggerFactory.getLogger(PasswordCryptoService.class);

    private static final String TRANSFORMATION = "RSA/ECB/PKCS1Padding";
    private static final int KEY_SIZE = 2048;

    private final PrivateKey privateKey;
    private final String publicKeyPem;

    public PasswordCryptoService(
            @Value("${rsa.private-key:}") String privateKeyConfig,
            @Value("${rsa.public-key:}") String publicKeyConfig) {
        try {
            if (StringUtils.hasText(privateKeyConfig)) {
                this.privateKey = parsePrivateKey(privateKeyConfig);
                PublicKey pub = StringUtils.hasText(publicKeyConfig)
                        ? parsePublicKey(publicKeyConfig)
                        : derivePublicKey(this.privateKey);
                this.publicKeyPem = toPem("PUBLIC KEY", pub.getEncoded());
            } else {
                KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
                generator.initialize(KEY_SIZE);
                KeyPair keyPair = generator.generateKeyPair();
                this.privateKey = keyPair.getPrivate();
                this.publicKeyPem = toPem("PUBLIC KEY", keyPair.getPublic().getEncoded());
                log.warn("未配置 rsa.private-key，已生成本次启动的临时 RSA 密钥对；重启后公钥会变化，生产请通过 RSA_PRIVATE_KEY 配置固定 PKCS#8 私钥");
            }
        } catch (Exception e) {
            throw new IllegalStateException("RSA 密钥初始化失败：" + e.getMessage(), e);
        }
    }

    /** 公钥 PEM（X.509 SubjectPublicKeyInfo），供前端 JSEncrypt 使用 */
    public String getPublicKeyPem() {
        return publicKeyPem;
    }

    /**
     * 兼容过渡：encrypted=true 时用私钥解密，否则按明文原样返回。
     * 解密失败抛出 IllegalArgumentException，由 GlobalExceptionHandler 返回 400。
     */
    public String resolvePassword(String value, boolean encrypted) {
        if (!encrypted) {
            return value;
        }
        return decrypt(value);
    }

    private String decrypt(String cipherBase64) {
        if (!StringUtils.hasText(cipherBase64)) {
            throw new IllegalArgumentException("密码不能为空");
        }
        try {
            byte[] cipherBytes = Base64.getMimeDecoder().decode(cipherBase64.trim());
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, privateKey);
            return new String(cipher.doFinal(cipherBytes), StandardCharsets.UTF_8);
        } catch (Exception e) {
            log.warn("RSA 密码解密失败（可能是密钥已轮换、密文被篡改或未按公钥加密）");
            throw new IllegalArgumentException("密码解密失败，请刷新页面重试");
        }
    }

    private static PrivateKey parsePrivateKey(String pem) throws Exception {
        byte[] der = decodePem(pem);
        try {
            return KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(der));
        } catch (Exception e) {
            throw new IllegalArgumentException("私钥格式不正确，仅支持 PKCS#8（openssl genpkey 生成）", e);
        }
    }

    private static PublicKey parsePublicKey(String pem) throws Exception {
        byte[] der = decodePem(pem);
        return KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(der));
    }

    /** 只配置私钥时从 CRT 参数推导公钥，免去再配一次 */
    private static PublicKey derivePublicKey(PrivateKey privateKey) throws Exception {
        if (!(privateKey instanceof RSAPrivateCrtKey crt)) {
            throw new IllegalStateException("无法从私钥推导公钥，请同时配置 rsa.public-key");
        }
        RSAPublicKeySpec spec = new RSAPublicKeySpec(crt.getModulus(), crt.getPublicExponent());
        return KeyFactory.getInstance("RSA").generatePublic(spec);
    }

    private static byte[] decodePem(String pem) {
        String cleaned = pem
                .replaceAll("-----BEGIN [^-]+-----", "")
                .replaceAll("-----END [^-]+-----", "")
                .replaceAll("\\s", "");
        return Base64.getDecoder().decode(cleaned);
    }

    private static String toPem(String type, byte[] der) {
        String body = Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII)).encodeToString(der);
        return "-----BEGIN " + type + "-----\n" + body + "\n-----END " + type + "-----";
    }
}
