package com.eqconfigurationmanager.transfer;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.time.Duration;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import com.eqconfigurationmanager.discovery.PeerDiscovery;
import com.eqconfigurationmanager.discovery.PeerDiscovery.Peer;
import com.eqconfigurationmanager.everquest.ConfigurationCopy;
import com.eqconfigurationmanager.everquest.ConfigurationCopy.ExportBundle;
import com.eqconfigurationmanager.everquest.ConfigurationCopy.ExportChoice;
import com.eqconfigurationmanager.everquest.ConfigurationCopy.ExportRequest;
import com.eqconfigurationmanager.everquest.ConfigurationCopy.FileDescription;
import com.eqconfigurationmanager.everquest.EverQuestCatalog;
import com.eqconfigurationmanager.storage.ApplicationDirectories;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

@Slf4j
@Service
public class RemoteCopies {

    public static final String API_PATH = "/api/copy";
    public static final String MACHINE_HEADER = "X-EQCM-Machine";
    public static final int MAX_REQUEST_BYTES = 16 * 1024;
    private static final int MAX_RESPONSE_BYTES = 24 * 1024 * 1024;
    private static final int NONCE_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final int MAX_IDENTITY_BYTES = 4096;
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DECODER = Base64.getUrlDecoder();

    private final ApplicationDirectories directories;
    private final EverQuestCatalog catalog;
    private final ConfigurationCopy copies;
    private final JsonMapper json;
    private final HttpClient http;
    private final SecureRandom random = new SecureRandom();
    private volatile AccessStore access = new AccessStore(null, null, Map.of());
    private boolean storeAvailable;

    public RemoteCopies(ApplicationDirectories directories, EverQuestCatalog catalog, ConfigurationCopy copies,
            JsonMapper json, HttpClient http) {
        this.directories = directories;
        this.catalog = catalog;
        this.copies = copies;
        this.json = json;
        this.http = http;
    }

    @PostConstruct
    void load() {
        try (var input = Files.newInputStream(store())) {
            access = java.util.Objects.requireNonNull(json.readValue(input, AccessStore.class));
            storeAvailable = true;
        } catch (NoSuchFileException e) {
            storeAvailable = true;
        } catch (IOException | JacksonException | IllegalArgumentException | NullPointerException e) {
            log.warn("Could not load copy access permissions", e);
        }
    }

    public boolean isAllowed(UUID peer) {
        return access.allowed().containsKey(peer);
    }

    public void setAllowed(Peer peer, boolean allowed) throws IOException {
        String publicKey = allowed ? remoteIdentity(peer).publicKey() : null;
        savePermission(peer.id(), publicKey);
    }

    public CopyIdentity identity() throws IOException {
        return new CopyIdentity(catalog.localMachine().id(), ensureKeys().publicKey());
    }

    private CopyIdentity remoteIdentity(Peer peer) throws IOException {
        var request = HttpRequest.newBuilder(endpoint(peer, "identity")).GET().build();
        var response = send(peer, request, MAX_IDENTITY_BYTES);
        if (response.statusCode() == 404) {
            throw new AccessDenied(peer.name() + " is running a version without copy access.");
        }
        if (response.statusCode() != 200) {
            throw new IOException("Could not read the copy identity for " + peer.name() + ".");
        }
        try {
            var identity = json.readValue(response.body(), CopyIdentity.class);
            if (identity == null || !peer.id().equals(identity.id())) {
                throw new IOException("The identity of " + peer.name() + " has changed. Refresh the peers list.");
            }
            decodePublicKey(identity.publicKey());
            return identity;
        } catch (JacksonException | GeneralSecurityException | IllegalArgumentException e) {
            throw new IOException("Could not verify the copy identity for " + peer.name() + ".", e);
        }
    }

    public List<ExportChoice> choices(Peer peer) throws IOException {
        byte[] response = exchange(peer, Operation.CHARACTERS, new byte[0]);
        return json.readValue(response, CharacterList.class).characters();
    }

    public ExportBundle download(Peer peer, ExportRequest request) throws IOException {
        byte[] response = exchange(peer, Operation.FILES, json.writeValueAsBytes(request));
        return json.readValue(response, ExportBundle.class);
    }

    public List<FileDescription> preview(Peer peer, ExportRequest request) throws IOException {
        byte[] response = exchange(peer, Operation.PREVIEW, json.writeValueAsBytes(request));
        return json.readValue(response, FileList.class).files();
    }

    public byte[] receive(Operation operation, UUID sender, byte[] packet) throws IOException, Unauthorized {
        String approvedKey = access.allowed().get(sender);
        if (approvedKey == null) {
            throw new Unauthorized();
        }
        UUID local = catalog.localMachine().id();
        byte[] context = context(operation, sender, local);
        byte[] key = sharedKey(approvedKey);
        byte[] request = open(key, packet, context);
        byte[] response;
        try {
            response = switch (operation) {
                case CHARACTERS -> success(json.writeValueAsBytes(new CharacterList(copies.exportChoices())));
                case PREVIEW -> success(json.writeValueAsBytes(new FileList(copies.exportPreview(json.readValue(request, ExportRequest.class)))));
                case FILES -> success(json.writeValueAsBytes(copies.export(json.readValue(request, ExportRequest.class))));
            };
        } catch (IOException | JacksonException e) {
            log.warn("Could not serve an approved configuration request", e);
            response = error("The source machine could not read the requested character configuration.");
        }
        if (response.length + NONCE_BYTES + TAG_BITS / 8 > MAX_RESPONSE_BYTES) {
            response = error("The requested configuration is too large to transfer.");
        }
        return seal(key, response, responseContext(context, packet));
    }

    private byte[] exchange(Peer peer, Operation operation, byte[] content) throws IOException {
        UUID local = catalog.localMachine().id();
        byte[] key = sharedKey(remoteIdentity(peer).publicKey());
        byte[] context = context(operation, local, peer.id());
        byte[] encrypted = seal(key, content, context);
        var request = HttpRequest.newBuilder(endpoint(peer, operation.path())).timeout(Duration.ofSeconds(8))
                .header(MACHINE_HEADER, local.toString()).header("Content-Type", "application/octet-stream")
                .POST(HttpRequest.BodyPublishers.ofByteArray(encrypted)).build();
        var response = send(peer, request, MAX_RESPONSE_BYTES);
        if (response.statusCode() == 403) {
            throw new AccessDenied(peer.name() + " has not allowed this machine to copy its files.");
        }
        if (response.statusCode() != 200) {
            throw new IOException(peer.name() + " could not complete the request (HTTP " + response.statusCode() + ").");
        }
        byte[] result;
        try {
            result = open(key, response.body(), responseContext(context, encrypted));
        } catch (Unauthorized e) {
            throw new IOException("Could not verify the response from " + peer.name() + ".", e);
        }
        if (result.length == 0) {
            throw new IOException("The source returned an empty response.");
        }
        if (result[0] != 0) {
            throw new IOException(new String(result, 1, result.length - 1, StandardCharsets.UTF_8));
        }
        return Arrays.copyOfRange(result, 1, result.length);
    }

    private static URI endpoint(Peer peer, String action) {
        return URI.create("http://" + peer.address() + ":" + PeerDiscovery.HTTP_PORT + API_PATH + "/" + action);
    }

    private HttpResponse<byte[]> send(Peer peer, HttpRequest request, int limit) throws IOException {
        var pending = http.sendAsync(request, response -> new LimitedBody(limit));
        try {
            return pending.get(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            pending.cancel(true);
            Thread.currentThread().interrupt();
            throw new IOException("The request was interrupted.", e);
        } catch (TimeoutException | ExecutionException e) {
            pending.cancel(true);
            throw new IOException("Could not reach " + peer.name() + ".", e);
        }
    }

    private synchronized void savePermission(UUID peer, String publicKey) throws IOException {
        var current = ensureKeys();
        var allowed = new LinkedHashMap<>(current.allowed());
        if (publicKey == null) {
            allowed.remove(peer);
        } else {
            allowed.put(peer, publicKey);
        }
        write(new AccessStore(current.publicKey(), current.privateKey(), allowed));
    }

    private synchronized AccessStore ensureKeys() throws IOException {
        if (!storeAvailable) {
            throw new IOException("The copy access file could not be loaded. See the application log.");
        }
        if (access.privateKey() == null) {
            try {
                var pair = KeyPairGenerator.getInstance("X25519").generateKeyPair();
                write(new AccessStore(ENCODER.encodeToString(pair.getPublic().getEncoded()),
                        ENCODER.encodeToString(pair.getPrivate().getEncoded()), access.allowed()));
            } catch (GeneralSecurityException e) {
                throw new IOException("Could not create this machine's copy identity.", e);
            }
        }
        return access;
    }

    private void write(AccessStore updated) throws IOException {
        Path file = store();
        Path temporary = Files.createTempFile(file.getParent(), ".copy-access-", ".tmp");
        try {
            json.writeValue(temporary.toFile(), updated);
            try {
                Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
            }
            access = updated;
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private Path store() throws IOException {
        return directories.getOrCreate().resolve("copy-access.json");
    }

    private byte[] sharedKey(String otherKey) throws IOException {
        var local = ensureKeys();
        try {
            var factory = KeyFactory.getInstance("X25519");
            var privateKey = factory.generatePrivate(new PKCS8EncodedKeySpec(DECODER.decode(local.privateKey())));
            var agreement = KeyAgreement.getInstance("X25519");
            agreement.init(privateKey);
            agreement.doPhase(decodePublicKey(otherKey), true);
            var digest = MessageDigest.getInstance("SHA-256");
            digest.update("eqcm-copy-v2".getBytes(StandardCharsets.US_ASCII));
            return digest.digest(agreement.generateSecret());
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new IOException("Could not establish an encrypted copy connection.", e);
        }
    }

    private static PublicKey decodePublicKey(String key) throws GeneralSecurityException {
        if (key == null || key.length() > MAX_IDENTITY_BYTES) {
            throw new GeneralSecurityException("Missing or invalid copy identity");
        }
        return KeyFactory.getInstance("X25519").generatePublic(new X509EncodedKeySpec(DECODER.decode(key)));
    }

    private byte[] seal(byte[] key, byte[] content, byte[] context) throws IOException {
        byte[] nonce = new byte[NONCE_BYTES];
        random.nextBytes(nonce);
        try {
            Cipher cipher = cipher(Cipher.ENCRYPT_MODE, key, context, nonce);
            return ByteBuffer.allocate(nonce.length + cipher.getOutputSize(content.length))
                    .put(nonce).put(cipher.doFinal(content)).array();
        } catch (GeneralSecurityException e) {
            throw new IOException("Could not encrypt the copy request.", e);
        }
    }

    private static byte[] open(byte[] key, byte[] packet, byte[] context) throws Unauthorized {
        if (packet.length < NONCE_BYTES + TAG_BITS / 8) {
            throw new Unauthorized();
        }
        try {
            byte[] nonce = Arrays.copyOf(packet, NONCE_BYTES);
            return cipher(Cipher.DECRYPT_MODE, key, context, nonce)
                    .doFinal(packet, NONCE_BYTES, packet.length - NONCE_BYTES);
        } catch (GeneralSecurityException e) {
            throw new Unauthorized();
        }
    }

    private static Cipher cipher(int mode, byte[] key, byte[] context, byte[] nonce) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, new SecretKeySpec(key, "AES"), new GCMParameterSpec(TAG_BITS, nonce));
        cipher.updateAAD(context);
        return cipher;
    }

    private static byte[] context(Operation operation, UUID requester, UUID receiver) {
        return ("eqcm-copy-v2/" + operation.path() + "/" + requester + "/" + receiver + "/")
                .getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] responseContext(byte[] context, byte[] request) {
        return ByteBuffer.allocate(context.length + NONCE_BYTES).put(context).put(request, 0, NONCE_BYTES).array();
    }

    private static byte[] success(byte[] data) {
        return ByteBuffer.allocate(data.length + 1).put((byte) 0).put(data).array();
    }

    private static byte[] error(String message) {
        byte[] data = message.getBytes(StandardCharsets.UTF_8);
        return ByteBuffer.allocate(data.length + 1).put((byte) 1).put(data).array();
    }

    public enum Operation {
        CHARACTERS, PREVIEW, FILES;

        public String path() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    public static class Unauthorized extends Exception {}

    public static class AccessDenied extends IOException {
        AccessDenied(String message) {
            super(message);
        }
    }

    public record CopyIdentity(UUID id, String publicKey) {}

    private record AccessStore(String publicKey, String privateKey, Map<UUID, String> allowed) {
        private AccessStore {
            allowed = Map.copyOf(allowed);
            if ((publicKey == null) != (privateKey == null)) {
                throw new IllegalArgumentException("Incomplete copy identity");
            }
        }
    }

    private record CharacterList(List<ExportChoice> characters) {}

    private record FileList(List<FileDescription> files) {}

    private static class LimitedBody implements HttpResponse.BodySubscriber<byte[]> {

        private final ByteArrayOutputStream body = new ByteArrayOutputStream();
        private final CompletableFuture<byte[]> result = new CompletableFuture<>();
        private final int limit;
        private Flow.Subscription subscription;

        LimitedBody(int limit) {
            this.limit = limit;
        }

        @Override
        public CompletionStage<byte[]> getBody() {
            return result;
        }

        @Override
        public void onSubscribe(Flow.Subscription incoming) {
            subscription = incoming;
            incoming.request(Long.MAX_VALUE);
        }

        @Override
        public void onNext(List<ByteBuffer> buffers) {
            for (ByteBuffer buffer : buffers) {
                if (buffer.remaining() > limit - body.size()) {
                    subscription.cancel();
                    result.completeExceptionally(new IOException("The response exceeded the transfer limit."));
                    return;
                }
                byte[] bytes = new byte[buffer.remaining()];
                buffer.get(bytes);
                body.writeBytes(bytes);
            }
        }

        @Override
        public void onError(Throwable failure) {
            result.completeExceptionally(failure);
        }

        @Override
        public void onComplete() {
            result.complete(body.toByteArray());
        }
    }
}
