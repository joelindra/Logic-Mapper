package burp;

import com.google.gson.*;

import java.io.*;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.util.*;

import javax.crypto.*;
import javax.crypto.spec.*;

/** Encrypted project files. No passphrase or file path is stored in the extension settings. */
final class ProjectStore {
    static final Gson JSON = new GsonBuilder().create();
    private static final byte[] MAGIC = {'L', 'M', 'A', 'P', 2};
    private static final SecureRandom RANDOM = new SecureRandom();
    static final int LIMIT = 128 * 1024 * 1024;
    final Path path;
    private final byte[] salt, key;
    private record Digests(byte[] file, byte[] content) {}

    private Digests saved;

    private ProjectStore(Path path, byte[] salt, char[] password) throws GeneralSecurityException {
        this.path = path;
        this.salt = salt;
        PBEKeySpec spec = new PBEKeySpec(password, salt, 600000, 256);
        try {
            key =
                    SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                            .generateSecret(spec)
                            .getEncoded();
        } finally {
            spec.clearPassword();
            Arrays.fill(password, '\0');
        }
    }

    void destroy() {
        Arrays.fill(key, (byte) 0);
    }

    private static byte[] random(int count) {
        byte[] data = new byte[count];
        RANDOM.nextBytes(data);
        return data;
    }

    static ProjectStore create(Path path, char[] password) throws GeneralSecurityException {
        return new ProjectStore(path, random(16), password);
    }

    record Opened(ProjectStore store, Assessment assessment) {}

    static Opened open(Path path, char[] password) throws IOException, GeneralSecurityException {
        ProjectStore store = null;
        try {
            byte[] file = read(path, LIMIT);
            try (ByteArrayInputStream input = new ByteArrayInputStream(file)) {
                if (!Arrays.equals(input.readNBytes(MAGIC.length), MAGIC) || file.length < 49)
                    throw new IOException("Not a supported Logic Mapper project");
                store = new ProjectStore(path, input.readNBytes(16), password);
                Cipher cipher = store.cipher(Cipher.DECRYPT_MODE, input.readNBytes(12));
                byte[] plain =
                        cipher.doFinal(file, file.length - input.available(), input.available());
                MessageDigest digest = MessageDigest.getInstance("SHA-256");
                store.saved = new Digests(digest.digest(file), digest.digest(plain));
                return new Opened(store, parse(plain));
            }
        } catch (Exception e) {
            if (store != null) store.destroy();
            throw e;
        } finally {
            Arrays.fill(password, '\0');
        }
    }

    private Cipher cipher(int mode, byte[] iv) throws GeneralSecurityException {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(mode, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, iv));
        c.updateAAD(MAGIC);
        return c;
    }

    record Version(Path file, long time, boolean named) {}

    Path folder() {
        return path.resolveSibling(path.getFileName() + ".history");
    }

    List<Version> versions() throws IOException {
        if (!Files.isDirectory(folder())) return List.of();
        List<Version> list = new ArrayList<>();
        try (DirectoryStream<Path> files = Files.newDirectoryStream(folder(), "*.lmap")) {
            for (Path f : files) {
                String name = f.getFileName().toString();
                if (name.matches("(auto|named|pending)-[0-9a-f-]{36}[.]lmap")
                        && Files.isRegularFile(f, LinkOption.NOFOLLOW_LINKS))
                    list.add(
                            new Version(
                                    f,
                                    Files.getLastModifiedTime(f).toMillis(),
                                    name.startsWith("named-")));
            }
        }
        list.sort(Comparator.comparingLong(Version::time).reversed());
        return list;
    }

    Assessment version(Version version, String projectId) throws Exception {
        byte[] file = read(version.file(), LIMIT);
        if (file.length < 49
                || !Arrays.equals(MAGIC, Arrays.copyOf(file, 5))
                || !Arrays.equals(salt, Arrays.copyOfRange(file, 5, 21)))
            throw new IOException(
                    "Different key. Open this copy separately using its original passphrase.");
        Assessment result =
                parse(
                        cipher(Cipher.DECRYPT_MODE, Arrays.copyOfRange(file, 21, 33))
                                .doFinal(file, 33, file.length - 33));
        Assessment.require(
                projectId.equals(result.projectId), "Snapshot belongs to a different engagement.");
        return result;
    }

    void named(Assessment a, String title) throws Exception {
        Assessment snapshot = a.copy();
        snapshot.snapshotName = title;
        Files.createDirectories(folder());
        Path dest = folder().resolve("named-" + UUID.randomUUID() + ".lmap");
        Path temp = Files.createTempFile(folder(), "snapshot-", ".tmp");
        try {
            writeEncrypted(temp, snapshot);
            replace(temp, dest);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private Digests writeEncrypted(Path temp, Assessment a)
            throws IOException, GeneralSecurityException {
        a.validate();
        byte[] iv = random(12);
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        MessageDigest content = MessageDigest.getInstance("SHA-256");
        try (OutputStream out =
                new DigestOutputStream(
                        new BufferedOutputStream(Files.newOutputStream(temp)), digest)) {
            out.write(MAGIC);
            out.write(salt);
            out.write(iv);
            CipherOutputStream encrypted = new CipherOutputStream(out, cipher(Cipher.ENCRYPT_MODE, iv));
            try (Writer w =
                    new BufferedWriter(
                            new OutputStreamWriter(
                                    new DigestOutputStream(encrypted, content),
                                    StandardCharsets.UTF_8))) {
                JSON.toJson(a, w);
            }
        }
        if (Files.size(temp) > LIMIT)
            throw new IOException("Project exceeds 128 MiB. Split this engagement.");
        return new Digests(digest.digest(), content.digest());
    }

    private boolean sameArchive(Path other) throws IOException {
        try (InputStream stream = Files.newInputStream(other)) {
            return Arrays.equals(stream.readNBytes(MAGIC.length), MAGIC)
                    && Arrays.equals(stream.readNBytes(salt.length), salt);
        }
    }

    void checkCurrent() throws IOException {
        if (saved != null && !unchanged(path, saved.file()))
            throw new IOException(
                    "Project changed or was removed. Use Save as to keep a separate copy.");
    }

    void save(Assessment a) throws IOException, GeneralSecurityException {
        Files.createDirectories(folder());
        Path temp = folder().resolve("pending-" + UUID.randomUUID() + ".lmap");
        try {
            Files.createFile(temp);
            Digests next = writeEncrypted(temp, a);
            // An unload can queue a second copy of the same revision behind an active save.
            if (saved != null && !MessageDigest.isEqual(saved.content(), next.content())) {
                checkCurrent();
                Path backup = folder().resolve("auto-" + UUID.randomUUID() + ".lmap");
                Files.copy(path, backup);
                if (!unchanged(backup, saved.file()) || !unchanged(path, saved.file())) {
                    Files.deleteIfExists(backup);
                    throw new IOException("Concurrent edit. Use Save as.");
                }
                int remaining = a.retention - 1;
                for (Version v : versions()) {
                    if (v.file().equals(backup)
                            || !v.file().getFileName().toString().startsWith("auto-")) continue;
                    if (sameArchive(v.file()) && remaining-- <= 0) Files.deleteIfExists(v.file());
                }
            }
            checkCurrent();
            replace(temp, path);
            saved = next;
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    static byte[] read(Path path, int limit) throws IOException {
        if (Files.size(path) > limit)
            throw new IOException("File exceeds " + limit / 1048576 + " MiB");
        try (InputStream in = Files.newInputStream(path)) {
            byte[] data = in.readNBytes(limit + 1);
            if (data.length > limit) throw new IOException("File too large");
            return data;
        }
    }

    static void atomic(Path path, byte[] bytes) throws IOException {
        Path temp = Files.createTempFile(path.toAbsolutePath().getParent(), "logic-", ".tmp");
        try {
            Files.write(temp, bytes);
            replace(temp, path);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static void replace(Path temp, Path dest) throws IOException {
        try {
            Files.move(
                    temp,
                    dest,
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(temp, dest, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static boolean unchanged(Path path, byte[] expected) throws IOException {
        if (!Files.isRegularFile(path) || Files.size(path) > LIMIT) return false;
        try (InputStream in = Files.newInputStream(path)) {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[65536];
            int count;
            while ((count = in.read(buffer)) != -1) digest.update(buffer, 0, count);
            return MessageDigest.isEqual(expected, digest.digest());
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    static Assessment parse(byte[] bytes) {
        JsonObject root =
                JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8)).getAsJsonObject();
        Assessment.require(
                root.has("schema")
                        && root.has("nodes")
                        && root.has("findings")
                        && root.has("projectId"),
                "Expected a full v2 or v3 project. Use Import v1 for older maps.");
        boolean migrate = root.get("schema").getAsInt() == 2;
        if (migrate) root.addProperty("schema", 3);
        for (JsonElement item : root.getAsJsonArray("nodes")) {
            JsonObject n = item.getAsJsonObject();
            Assessment.require(
                    n.has("id")
                            && n.has("title")
                            && n.has("evidence")
                            && n.has("rules")
                            && n.has("links"),
                    "Incomplete step in project.");
            if (migrate) {
                int index = 0;
                for (JsonElement rule : n.getAsJsonArray("rules")) {
                    String stable =
                            root.get("projectId").getAsString()
                                    + "/"
                                    + n.get("id").getAsString()
                                    + "/"
                                    + index++;
                    rule.getAsJsonObject()
                            .addProperty(
                                    "id",
                                    UUID.nameUUIDFromBytes(stable.getBytes(StandardCharsets.UTF_8))
                                            .toString());
                }
            }
        }
        Assessment a = JSON.fromJson(root, Assessment.class);
        a.validate();
        return a;
    }

    // v1 stored method, URL and headers separately, so its wire representation is unavailable.
    static Assessment legacy(String json) throws IOException {
        JsonObject root = JsonParser.parseString(json).getAsJsonObject();
        if (root.has("schema") || !root.has("nodes") || root.getAsJsonArray("nodes").isEmpty())
            throw new IOException("Expected a v1 map with nodes.");
        Assessment result = new Assessment();
        result.name = "Imported map";
        Map<String, RequestNode> mapping = new LinkedHashMap<>();
        for (JsonElement el : root.getAsJsonArray("nodes")) {
            JsonObject entry = el.getAsJsonObject();
            RequestNode n = new RequestNode();
            String key = entry.get("id").getAsString();
            Assessment.require(mapping.put(key, n) == null, "Duplicate legacy node");
            String method = entry.get("method").getAsString();
            String url = entry.get("url").getAsString();
            n.title = entry.has("displayName") ? entry.get("displayName").getAsString() : method;
            n.notes = entry.has("notes") ? entry.get("notes").getAsString() : "";
            n.x = Math.max(0, entry.get("x").getAsInt());
            n.y = Math.max(0, entry.get("y").getAsInt());
            boolean mock = method.equals("NOTE") && url.equals("http://logic.mapper/custom-note");
            String resp = entry.has("responseRaw") ? entry.get("responseRaw").getAsString() : "";
            byte[] body = Base64.getDecoder().decode(entry.get("body").getAsString());
            if (!mock || body.length > 0 || !resp.isEmpty()) {
                URI uri = URI.create(url);
                boolean tls = "https".equalsIgnoreCase(uri.getScheme());
                Assessment.require(
                        uri.getHost() != null && (tls || "http".equalsIgnoreCase(uri.getScheme())),
                        "Invalid legacy URL");
                String path = uri.getRawPath().isEmpty() ? "/" : uri.getRawPath();
                if (uri.getRawQuery() != null) path += "?" + uri.getRawQuery();
                StringBuilder head = new StringBuilder(method + " " + path + " HTTP/1.1\r\n");
                if (entry.has("headers"))
                    for (JsonElement h : entry.getAsJsonArray("headers"))
                        head.append(h.getAsString()).append("\r\n");
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                bytes.write(head.append("\r\n").toString().getBytes(StandardCharsets.ISO_8859_1));
                bytes.write(body);
                n.evidence.add(
                        Evidence.create(
                                "Legacy",
                                "Reconstructed from v1",
                                uri.getHost(),
                                uri.getPort() == -1 ? (tls ? 443 : 80) : uri.getPort(),
                                tls,
                                bytes.toByteArray(),
                                resp.isEmpty() ? null : Base64.getDecoder().decode(resp)));
            }
            result.nodes.add(n);
        }
        for (JsonElement el : root.getAsJsonArray("nodes")) {
            JsonObject entry = el.getAsJsonObject();
            RequestNode source = mapping.get(entry.get("id").getAsString());
            if (entry.has("connections"))
                for (JsonElement target : entry.getAsJsonArray("connections")) {
                    RequestNode to = mapping.get(target.getAsString());
                    Assessment.require(to != null && to != source, "Invalid legacy connection");
                    source.connect(to, "", "Assumed");
                }
        }
        result.validate();
        return result;
    }
}
