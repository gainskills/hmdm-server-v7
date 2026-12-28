package com.hmdm.service;

import com.google.inject.Inject;
import com.google.inject.Singleton;
import com.hmdm.util.FileUtil;
import org.apache.commons.io.FileUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.crypto.Cipher;
import javax.crypto.NoSuchPaddingException;
import jakarta.inject.Named;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.*;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;

/**
 * <p>A service to use for asymmetric encryption to get sensitive data from the front-end.</p>
 *
 * @author seva
 */
@Singleton
public class RsaKeyService {
    private static final Logger logger = LoggerFactory.getLogger(RsaKeyService.class);

    // Relative to base directory
    private static String pvtKeyFileName = "private.key";
    private static String pubKeyFileName = "public.key";

    private String baseDirectory;

    @Inject
    public RsaKeyService(@Named("base.directory") String baseDirectory) {
        this.baseDirectory = baseDirectory;
    }

    public synchronized boolean generateKeys() {
        try {
            KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
            kpg.initialize(2048);
            KeyPair kp = kpg.generateKeyPair();
            Key pub = kp.getPublic();
            logger.info("Public key format: {}", pub.getFormat());
            Key pvt = kp.getPrivate();
            logger.info("Private key format: {}", pvt.getFormat());
            if (baseDirectory == null || baseDirectory.isEmpty()) {
                logger.error("Failed to initialize RSA key: base.directory not initialized");
                return false;
            }
            File baseDir = new File(baseDirectory);
            if (!baseDir.exists()) {
                baseDir.mkdirs();
            }
            File pubFile = new File(baseDir, pubKeyFileName);
            File pvtFile = new File(baseDir, pvtKeyFileName);
            FileUtils.writeByteArrayToFile(pubFile, pub.getEncoded());
            java.nio.file.Path pvtPath = pvtFile.toPath();
            try {
                java.nio.file.Files.deleteIfExists(pvtPath);
                java.nio.file.Files.createFile(pvtPath,
                        PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
                java.nio.file.Files.write(pvtPath, pvt.getEncoded());
            } catch (UnsupportedOperationException ignored) {
                // Non-POSIX filesystem
                FileUtils.writeByteArrayToFile(pvtFile, pvt.getEncoded());
            }
            cachedPublicKey = kp.getPublic();
            cachedPrivateKey = kp.getPrivate();
        } catch (NoSuchAlgorithmException e) {
            logger.error("Failed to initialize RSA key: no such algorithm", e);
            return false;
        } catch (IOException e) {
            logger.error("Failed to initialize RSA key: failed to save keys to a file", e);
            return false;
        }
        return true;
    }

    private volatile PrivateKey cachedPrivateKey;
    private volatile PublicKey cachedPublicKey;

    // Return the private key for using asymmetric encryption at the front-end
    // If it doesn't exist, generate and save it
    public PrivateKey getPrivateKey() {
        PrivateKey key = cachedPrivateKey;
        if (key != null) {
            return key;
        }
        synchronized (this) {
            if (cachedPrivateKey != null) {
                return cachedPrivateKey;
            }
            File keyFile = new File(baseDirectory, pvtKeyFileName);
            if (!keyFile.exists() && !generateKeys()) {
                return null;
            }
            if (!keyFile.exists()) {
                return null;
            }
            try {
                byte[] bytes = FileUtils.readFileToByteArray(keyFile);
                PKCS8EncodedKeySpec ks = new PKCS8EncodedKeySpec(bytes);
                KeyFactory kf = KeyFactory.getInstance("RSA");
                cachedPrivateKey = kf.generatePrivate(ks);
                return cachedPrivateKey;
            } catch (Exception e) {
                logger.error("Failed to load RSA private key", e);
                return null;
            }
        }
    }

    // Return the public key for using asymmetric encryption at the front-end
    // If it doesn't exist, generate and save it
    public PublicKey getPublicKey() {
        PublicKey key = cachedPublicKey;
        if (key != null) {
            return key;
        }
        synchronized (this) {
            if (cachedPublicKey != null) {
                return cachedPublicKey;
            }
            File keyFile = new File(baseDirectory, pubKeyFileName);
            if (!keyFile.exists() && !generateKeys()) {
                return null;
            }
            if (!keyFile.exists()) {
                return null;
            }
            try {
                byte[] bytes = FileUtils.readFileToByteArray(keyFile);
                X509EncodedKeySpec ks = new X509EncodedKeySpec(bytes);
                KeyFactory kf = KeyFactory.getInstance("RSA");
                cachedPublicKey = kf.generatePublic(ks);
                return cachedPublicKey;
            } catch (Exception e) {
                logger.error("Failed to load RSA public key", e);
                return null;
            }
        }
    }

    public String decrypt(byte[] encrypted) {
        try {
            Cipher cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding");
            cipher.init(Cipher.DECRYPT_MODE, getPrivateKey());
            cipher.update(encrypted);
            byte[] result = cipher.doFinal();
            return new String(result, StandardCharsets.UTF_8);
        } catch (Exception e) {
            logger.error("Failed to decrypt string: " + e.getMessage());
            return null;
        }
    }
}
