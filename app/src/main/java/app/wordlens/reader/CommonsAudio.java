package app.wordlens.reader;

import android.content.Context;
import android.net.Uri;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.FileNotFoundException;
import java.util.HashMap;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Locale;
import java.util.UUID;
import javax.net.ssl.HttpsURLConnection;

/** Direct Commons recordings. The original file page supplies attribution and licensing on demand. */
final class CommonsAudio {
    private static final int MAX_BYTES = 512 * 1024;
    private static final String FILE_PAGE = "https://commons.wikimedia.org/wiki/File:";
    private static Map<String, String> uk;
    final File file;
    final String author, page, license, licenseUrl;
    final long offset;

    private CommonsAudio(File file) throws IOException {
        this.file = file;
        try (FileInputStream input = new FileInputStream(file);
             DataInputStream data = new DataInputStream(input)) {
            author = data.readUTF();
            page = data.readUTF();
            license = data.readUTF();
            licenseUrl = data.readUTF();
            offset = input.getChannel().position();
            int magic = data.readInt();
            if (magic != 0x4f676753 && magic != 0x52494646) throw new IOException("Unsupported audio");
            if (!page.startsWith(FILE_PAGE)) throw new IOException("Invalid source");
        }
    }

    static String normalize(String word) {
        String value = word.replace('’', '\'').replace('‑', '-');
        if (value.length() > 64 || !value.matches("[A-Za-z]+(?:['-][A-Za-z]+)*")) return "";
        return value.toLowerCase(Locale.US);
    }

    static CommonsAudio find(Context context, String word, boolean british, boolean online) throws Exception {
        File cache = context.getCacheDir();
        String key = normalize(word);
        if (key.isEmpty()) return null;
        File dir = new File(cache, "word-audio");
        String id = UUID.nameUUIDFromBytes(((british ? "gb:" : "us:") + key)
                .getBytes(StandardCharsets.UTF_8)).toString();
        File file = new File(dir, id + ".clip");
        if (file.isFile()) {
            try {
                CommonsAudio hit = new CommonsAudio(file);
                file.setLastModified(System.currentTimeMillis());
                return hit;
            } catch (IOException invalid) {
                // Cancelling a tap may interrupt the file channel. Never discard a good clip
                // on a read failure. A successful online fetch will replace damaged data.
                if (Thread.currentThread().isInterrupted()) throw invalid;
            }
        }
        if (!online) return null;
        String indexed = british ? ukEntry(context, key) : null;
        String name = indexed == null ? (british ? "En-uk-" : "En-us-") + key + ".ogg"
                : indexed.substring(0, indexed.indexOf('\t'));
        byte[] audio;
        try {
            audio = get(upload(name), MAX_BYTES);
        } catch (FileNotFoundException missing) {
            // Nonstandard names outside the bundled directory. Do not fetch licensing metadata.
            name = alternate(key, british);
            if (name == null) return null;
            audio = get(upload(name), MAX_BYTES);
        }
        if (indexed != null && indexed.startsWith(name + "\t")) {
            String digest = String.format(Locale.ROOT, "%040x", new java.math.BigInteger(1,
                    MessageDigest.getInstance("SHA-1").digest(audio)));
            if (!indexed.endsWith("\t" + digest)) throw new IOException("Recording changed");
        }
        if (Thread.currentThread().isInterrupted()) return null;
        if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) return null;
        File temp = File.createTempFile("voice", ".tmp", dir);
        try {
            try (DataOutputStream out = new DataOutputStream(new FileOutputStream(temp))) {
                // Retain compatibility with previously cached four-field headers.
                out.writeUTF("");
                out.writeUTF(FILE_PAGE + Uri.encode(name, "()'"));
                out.writeUTF("");
                out.writeUTF("");
                out.write(audio);
            }
            new CommonsAudio(temp);
            if (!temp.renameTo(file)) return null;
            trim(dir);
            return new CommonsAudio(file);
        } finally { temp.delete(); }
    }

    private static synchronized String ukEntry(Context context, String key) throws IOException {
        if (uk == null) {
            Map<String, String> entries = new HashMap<>();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                    context.getAssets().open("uk-recordings.tsv"), StandardCharsets.UTF_8))) {
                for (String line; (line = reader.readLine()) != null;) {
                    int tab = line.indexOf('\t');
                    if (tab > 0) entries.put(line.substring(0, tab), line.substring(tab + 1));
                }
            }
            uk = entries;
        }
        return uk.get(key);
    }

    private static URL upload(String name) throws Exception {
        // MD5 only determines the MediaWiki directory name.
        byte bucket = MessageDigest.getInstance("MD5").digest(name.getBytes(StandardCharsets.UTF_8))[0];
        String hex = String.format(Locale.ROOT, "%02x", bucket & 255);
        return new URL("https://upload.wikimedia.org/wikipedia/commons/"
                + hex.charAt(0) + "/" + hex + "/" + Uri.encode(name, "()'"));
    }

    private static String alternate(String key, boolean british) throws Exception {
        String[] variants = british ? new String[]{"En-gb-", "En-UK-"} : new String[]{"En-US-", "En-us-ne-"};
        String titles = "File:" + variants[0] + key + ".ogg|File:" + variants[1] + key + ".ogg";
        byte[] data = get(new URL("https://commons.wikimedia.org/w/api.php?action=query&format=json"
                + "&formatversion=2&titles=" + URLEncoder.encode(titles, "UTF-8")), 16384);
        JSONArray pages = new JSONObject(new String(data, StandardCharsets.UTF_8))
                .getJSONObject("query").getJSONArray("pages");
        for (int i = 0; i < pages.length(); i++) {
            JSONObject page = pages.getJSONObject(i);
            if (page.has("missing")) continue;
            for (String variant : variants) {
                String name = variant + key + ".ogg";
                if (("File:" + name).equals(page.optString("title"))) return name;
            }
        }
        return null;
    }

    private static byte[] get(URL url, int limit) throws IOException {
        if (Thread.currentThread().isInterrupted()) throw new IOException("Cancelled");
        HttpsURLConnection request = (HttpsURLConnection) url.openConnection();
        request.setInstanceFollowRedirects(false);
        request.setConnectTimeout(3500);
        request.setReadTimeout(3500);
        request.setRequestProperty("User-Agent", "WordLens/0.9.1 (https://github.com/manifoldsss/Translator)");
        try {
            if (request.getResponseCode() == 404) throw new FileNotFoundException();
            if (request.getResponseCode() != 200 || request.getContentLength() > limit) throw new IOException();
            try (InputStream in = request.getInputStream()) {
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                for (int n; (n = in.read(buf)) != -1;) {
                    if (Thread.currentThread().isInterrupted() || bytes.size() + n > limit) throw new IOException();
                    bytes.write(buf, 0, n);
                }
                return bytes.toByteArray();
            }
        } finally { request.disconnect(); }
    }

    private static void trim(File dir) {
        File[] files = dir.listFiles((folder, name) -> name.endsWith(".clip"));
        if (files == null || files.length <= 128) return;
        Arrays.sort(files, (a, b) -> Long.compare(a.lastModified(), b.lastModified()));
        for (int i = 0; i < files.length - 128; i++) files[i].delete();
    }
}
