package dev.local.newsoul;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/** 从用户填写的接口地址与密钥自动拉取可用模型列表（OpenAI / Anthropic 兼容）。 */
final class AiModelList {
    private AiModelList() {}

    static List<String> fetch(String endpoint, String apiKey) throws Exception {
        Exception last = null;
        for (String url : candidateUrls(endpoint)) {
            try {
                List<String> ids = fetchFrom(url, apiKey);
                if (!ids.isEmpty()) return ids;
            } catch (Exception error) { last = error; }
        }
        throw last != null ? last : new Exception("无法获取模型列表");
    }

    static List<String> candidateUrls(String endpoint) {
        LinkedHashSet<String> urls = new LinkedHashSet<>();
        String value = endpoint == null ? "" : endpoint.trim();
        while (value.endsWith("/")) value = value.substring(0, value.length() - 1);
        String base = value;
        if (base.endsWith("/chat/completions"))
            base = base.substring(0, base.length() - "/chat/completions".length());
        if (!base.isEmpty()) urls.add(base + "/models");
        try {
            URI uri = URI.create(base);
            if (uri.getScheme() != null && uri.getAuthority() != null) {
                String origin = uri.getScheme() + "://" + uri.getAuthority();
                urls.add(origin + "/v1/models");
                urls.add(origin + "/models");
            }
        } catch (Throwable ignored) {}
        return new ArrayList<>(urls);
    }

    private static List<String> fetchFrom(String url, String apiKey) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        try {
            connection.setConnectTimeout(8000);
            connection.setReadTimeout(12000);
            connection.setRequestMethod("GET");
            connection.setRequestProperty("Accept", "application/json");
            connection.setRequestProperty("anthropic-version", "2023-06-01");
            if (apiKey != null && !apiKey.trim().isEmpty()) {
                connection.setRequestProperty("Authorization", "Bearer " + apiKey.trim());
                connection.setRequestProperty("x-api-key", apiKey.trim());
            }
            int status = connection.getResponseCode();
            if (status < 200 || status >= 300) throw new Exception("HTTP " + status);
            String body;
            try (InputStream input = connection.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                int count;
                while ((count = input.read(buffer)) > 0) {
                    out.write(buffer, 0, count);
                    if (out.size() > 512 * 1024) break;
                }
                body = new String(out.toByteArray(), StandardCharsets.UTF_8);
            }
            return parse(body);
        } finally { connection.disconnect(); }
    }

    static List<String> parse(String body) {
        List<String> ids = new ArrayList<>();
        try {
            String text = body.trim();
            JSONArray array = text.startsWith("[") ? new JSONArray(text) : null;
            if (array == null) {
                JSONObject root = new JSONObject(text);
                array = root.optJSONArray("data");
                if (array == null) array = root.optJSONArray("models");
            }
            if (array != null) {
                for (int i = 0; i < array.length(); i++) {
                    Object item = array.opt(i);
                    String id = null;
                    if (item instanceof String) id = (String) item;
                    else if (item instanceof JSONObject) {
                        JSONObject object = (JSONObject) item;
                        id = object.optString("id", "");
                        if (id.isEmpty()) id = object.optString("name", "");
                        if (id.isEmpty()) id = object.optString("model", "");
                    }
                    if (id != null) {
                        id = id.trim();
                        if (!id.isEmpty() && !ids.contains(id)) ids.add(id);
                    }
                }
            }
        } catch (Throwable ignored) {}
        return ids;
    }
}
