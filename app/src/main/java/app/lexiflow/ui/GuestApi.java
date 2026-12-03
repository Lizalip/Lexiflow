package app.lexiflow.ui;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import javax.net.ssl.HttpsURLConnection;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Transport for the existing R07 contract. The build supplies a trusted HTTPS origin. */
final class GuestApi {
    private final URI origin;
    record Account(String id,String name,String role,boolean premium,Instant validUntil,boolean demoPayment) {
        boolean premiumNow() { return premium && validUntil != null && Instant.now().isBefore(validUntil); }
    }
    record Session(String token,Account account) {}
    record Link(String id,String name) {}
    record Word(String entry,String sense) {}
    record Assignment(String id,String title,String linkId,String packageHash,String language,
                      List<Word> words,Integer mastered,long revision) {}
    record AssignmentDraft(String title,String linkId,String packageHash,String language,List<Word> words) {}
    record Dashboard(List<Link> links,List<Assignment> assignments) {}

    static final class Rejected extends IOException {
        final int status;
        Rejected(int status) { super("R07 HTTP " + status); this.status = status; }
    }

    GuestApi(URI origin) { this.origin = origin; }

    static URI validOrigin(String value) {
        if (value == null || value.trim().isEmpty()) return null;
        try {
            var uri = URI.create(value);
            if (!"https".equals(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null
                    || uri.getQuery() != null || uri.getFragment() != null
                    || !(uri.getPath().isEmpty() || "/".equals(uri.getPath()))) return null;
            return uri;
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    static boolean validCode(String code) { return code.matches("[A-Za-z0-9_-]{22}"); }
    static boolean validToken(String token) { return token.matches("[A-Za-z0-9_-]{43}"); }

    Session exchange(String code) throws IOException, JSONException {
        if (!validCode(code)) throw new IllegalArgumentException("Invalid one-time code");
        var object = new JSONObject(request("POST","/v1/auth/exchange",null,new JSONObject().put("code",code)));
        String token = object.getString("access_token");
        if (!"Bearer".equals(object.getString("token_type")) || !validToken(token)
                || !Instant.parse(object.getString("expires_at")).isAfter(Instant.now())) {
            throw new JSONException("Invalid session response");
        }
        return new Session(token,account(object.getJSONObject("me")));
    }

    Account me(String token) throws IOException, JSONException {
        return account(new JSONObject(request("GET","/v1/me",token,null)));
    }

    void logout(String token) throws IOException { request("POST","/v1/auth/logout",token,null); }

    Dashboard dashboard(String token) throws IOException, JSONException {
        var links = new ArrayList<Link>();
        var linkRows = new JSONArray(request("GET","/v1/links",token,null));
        for (int i=0;i<linkRows.length();i++) {
            var row = linkRows.getJSONObject(i);
            links.add(new Link(row.getString("id"),name(row)));
        }
        var assignments = new ArrayList<Assignment>();
        var assignmentRows = new JSONArray(request("GET","/v1/assignments",token,null));
        for (int i=0;i<assignmentRows.length();i++) assignments.add(assignment(assignmentRows.getJSONObject(i)));
        return new Dashboard(List.copyOf(links),List.copyOf(assignments));
    }

    String invite(String token) throws IOException, JSONException {
        var response = new JSONObject(request("POST","/v1/student/invite",token,null));
        String link = response.getString("url");
        URI invite = URI.create(link);
        if (!"https".equals(invite.getScheme()) || !"t.me".equals(invite.getHost())
                || invite.getUserInfo() != null || invite.getPort() != -1) throw new JSONException("Invalid Telegram URL");
        return link;
    }

    void revokeLink(String token,String id) throws IOException {
        request("POST","/v1/links/"+pathId(id)+"/revoke",token,null);
    }

    void createAssignment(String token,AssignmentDraft draft,String requestId) throws IOException, JSONException {
        var items = new JSONArray();
        for (var word : draft.words()) {
            items.put(new JSONObject().put("entry_id",word.entry()).put("sense_id",word.sense()));
        }
        var payload = new JSONObject().put("client_request_id",requestId).put("link_id",draft.linkId())
                .put("title",draft.title()).put("package_sha256",draft.packageHash())
                .put("target_lang",draft.language()).put("items",items);
        request("POST","/v1/assignments",token,payload);
    }

    void syncProgress(String token,Assignment assignment,int mastered) throws IOException, JSONException {
        var body = new JSONObject().put("mastered_count",mastered).put("package_sha256",assignment.packageHash())
                .put("revision",Math.addExact(assignment.revision(),1));
        request("PUT","/v1/assignments/"+pathId(assignment.id())+"/progress",token,body);
    }

    void revokeAssignment(String token,String id) throws IOException {
        request("POST","/v1/assignments/"+pathId(id)+"/revoke",token,null);
    }

    private static String pathId(String id) {
        if (!id.matches("[A-Za-z0-9_-]{1,128}")) throw new IllegalArgumentException("Invalid R07 ID");
        return id;
    }

    static Assignment assignment(JSONObject row) throws JSONException {
        var words = new ArrayList<Word>();
        var items = row.getJSONArray("items");
        if (items.length()<1 || items.length()>500) throw new JSONException("Invalid assignment count");
        for (int i=0;i<items.length();i++) {
            var word = items.getJSONObject(i);
            words.add(new Word(word.getString("entry_id"),word.getString("sense_id")));
        }
        var progress = row.getJSONObject("progress");
        Integer mastered = progress.get("mastered_count") == JSONObject.NULL
                ? null : progress.getInt("mastered_count");
        long revision = progress.getLong("revision");
        if (!validProgress(mastered,progress.getInt("total"),words.size(),revision)
                || new java.util.HashSet<>(words).size()!=words.size()) throw new JSONException("Invalid progress");
        return new Assignment(row.getString("id"),row.getString("title"),row.getString("link_id"),
                row.getString("package_sha256"),row.getString("target_lang"),List.copyOf(words),mastered,revision);
    }

    static boolean validProgress(Integer mastered,int total,int assigned,long revision) {
        return total == assigned && (mastered == null || mastered >= 0 && mastered <= assigned) && revision >= 0;
    }

    private static Account account(JSONObject object) throws JSONException {
        String role = object.getString("role");
        var entitlement = object.getJSONObject("entitlement");
        String tier = entitlement.getString("tier");
        if (!List.of("student","teacher").contains(role) || !List.of("free","premium").contains(tier)) {
            throw new JSONException("Unrecognized role or entitlement");
        }
        Instant expiry = entitlement.isNull("valid_until") ? null : Instant.parse(entitlement.getString("valid_until"));
        String id = object.getString("account_id");
        if (!validCode(id)) throw new JSONException("Invalid account identifier");
        return new Account(id,name(object),role,"premium".equals(tier),expiry,entitlement.getBoolean("demo_payment"));
    }

    private static String name(JSONObject row) throws JSONException {
        return (row.getString("first_name") + " " + row.getString("last_name")).trim();
    }

    private String request(String method,String path,String token,JSONObject body) throws IOException {
        var connection = (HttpsURLConnection)origin.resolve(path).toURL().openConnection();
        try {
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(5000);
            connection.setReadTimeout(7000);
            connection.setUseCaches(false);
            connection.setRequestMethod(method);
            connection.setRequestProperty("Accept","application/json");
            if (token != null) connection.setRequestProperty("Authorization","Bearer " + token);
            if (body != null) {
                byte[] content = body.toString().getBytes(StandardCharsets.UTF_8);
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type","application/json");
                connection.setFixedLengthStreamingMode(content.length);
                try (var stream = connection.getOutputStream()) { stream.write(content); }
            }
            int status = connection.getResponseCode();
            if (status != 200 && status != 201) throw new Rejected(status);
            try (var stream = connection.getInputStream()) {
                var response = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                for (int count; (count = stream.read(buffer)) != -1;) {
                    if (response.size()+count > 1_000_000) throw new IOException("R07 response too large");
                    response.write(buffer,0,count);
                }
                return new String(response.toByteArray(),StandardCharsets.UTF_8);
            }
        } finally {
            connection.disconnect();
        }
    }
}
