package shrub.post;

import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Posts a line to Discord, either through the webhook in config.yml (discord-webhook) or, if that's
 * blank, as the Discord Statusbot plugin's bot in every channel Statusbot is registered in.
 * The webhook URL and the bot token are secrets, so neither is ever logged.
 */
final class Discord {
    private static final Pattern WEBHOOK = Pattern.compile("https://(?:ptb\\.|canary\\.)?discord(?:app)?\\.com/api/(?:v\\d+/)?webhooks/\\d+/[\\w-]+");
    private static final Pattern TOKEN = Pattern.compile("\"bot_token\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern CHANNEL_ID = Pattern.compile("\\d{15,21}");
    private static final Pattern MARKDOWN = Pattern.compile("([\\\\*_~`|>#\\[\\]()-])");

    /** One place to post to. `auth` is null for a webhook, whose URL is its own key. */
    private record Target(String label, String url, String auth) { }

    private final JavaPlugin plugin;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    Discord(JavaPlugin plugin) { this.plugin = plugin; }

    /** Sends asynchronously. `emoji` is put in front unescaped; the rest is escaped so names stay literal. */
    void post(String emoji, String line) {
        if (!plugin.isEnabled()) return;
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> send(emoji + " " + escape(line)));
    }

    /** Text with Discord's formatting characters escaped, so _Steve_ stays _Steve_. */
    static String escape(String s) { return MARKDOWN.matcher(s).replaceAll("\\\\$1"); }

    /** Where messages go, for the console and preview commands. Never contains a secret. */
    String where() {
        String hook = webhook();
        if (!hook.isEmpty()) return WEBHOOK.matcher(hook).matches() ? "the webhook in config.yml" : "nowhere: discord-webhook isn't a Discord webhook URL";
        if (token() == null) return "nowhere: set discord-webhook in config.yml";
        int n = channels().size();
        return n == 0 ? "nowhere: Statusbot has no channel registered" : n + (n == 1 ? " channel" : " channels") + " through Statusbot";
    }

    /** Posts right now (call off the main thread). Returns a short summary for test commands. */
    String send(String content) {
        List<Target> targets = targets();
        if (targets.isEmpty()) return "Not sent, posting to " + where();
        // allowed_mentions: whatever a name or an item says, nobody is ever pinged
        String body = "{\"content\":" + json(content.length() > 2000 ? content.substring(0, 2000) : content) + ",\"allowed_mentions\":{\"parse\":[]}}";
        int ok = 0;
        for (Target t : targets) {
            try {
                int status = deliver(t, body);
                if (status / 100 == 2) ok++;
                else plugin.getLogger().warning("Discord refused a message for " + t.label + " (HTTP " + status + explain(status, t) + ")");
            } catch (IOException e) {
                // the exception's own text could contain the webhook URL
                plugin.getLogger().warning("Couldn't reach Discord: " + e.getClass().getSimpleName());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        return "Sent to " + ok + " of " + targets.size();
    }

    private int deliver(Target t, String body) throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(t.url))
                .timeout(Duration.ofSeconds(15))
                .header("Content-Type", "application/json")
                .header("User-Agent", "DiscordBot (https://github.com/Tann2019/shrub-post, 1.1) ShrubPost")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
        if (t.auth != null) request.header("Authorization", t.auth);
        HttpResponse<Void> r = http.send(request.build(), HttpResponse.BodyHandlers.discarding());
        if (r.statusCode() != 429) return r.statusCode();
        // too many at once: wait as long as Discord asks (10 s at most) and try one more time
        double wait = r.headers().firstValue("Retry-After").map(Discord::seconds).orElse(2.0);
        Thread.sleep((long) (Math.max(0.5, Math.min(10, wait)) * 1000));
        return http.send(request.build(), HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    private static double seconds(String s) {
        try { return Double.parseDouble(s); } catch (NumberFormatException e) { return 2; }
    }

    private static String explain(int status, Target t) {
        if (status == 401) return t.auth == null ? ", the webhook URL is wrong" : ", the Statusbot token is wrong or was reset";
        if (status == 404) return t.auth == null ? ", the webhook was deleted" : ", the channel is gone";
        if (status == 403) return ", the bot can't post there";
        return "";
    }

    // ------------------------------------------------------------------ where to post

    private List<Target> targets() {
        String hook = webhook();
        if (!hook.isEmpty()) return WEBHOOK.matcher(hook).matches() ? List.of(new Target("the webhook", hook, null)) : List.of();
        String token = token();
        List<Target> out = new ArrayList<>();
        if (token != null) {
            for (String id : channels()) out.add(new Target("channel " + id, "https://discord.com/api/v10/channels/" + id + "/messages", "Bot " + token));
        }
        return out;
    }

    private String webhook() {
        String s = plugin.getConfig().getString("discord-webhook", "");
        return s == null ? "" : s.trim();
    }

    private Path statusbot() { return plugin.getDataFolder().toPath().getParent().resolve("Statusbot"); }

    /** Read every time, so a new token or a newly registered channel works without a restart. */
    private String token() {
        try {
            Matcher m = TOKEN.matcher(Files.readString(statusbot().resolve("statusbot_config.yml")));
            return m.find() && !m.group(1).isBlank() ? m.group(1).trim() : null;
        } catch (IOException e) {
            return null;
        }
    }

    private List<String> channels() {
        List<String> ids = new ArrayList<>();
        try {
            Matcher m = CHANNEL_ID.matcher(Files.readString(statusbot().resolve("Statusbot_Data").resolve("message_text_channels.txt")));
            while (m.find()) if (!ids.contains(m.group())) ids.add(m.group());
        } catch (IOException ignored) {
            // no channels registered yet
        }
        return ids;
    }

    private static String json(String s) {
        StringBuilder b = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> b.append("\\\"");
                case '\\' -> b.append("\\\\");
                case '\n' -> b.append("\\n");
                case '\r' -> b.append("\\r");
                case '\t' -> b.append("\\t");
                default -> {
                    if (c < 0x20) b.append(String.format("\\u%04x", (int) c));
                    else b.append(c);
                }
            }
        }
        return b.append('"').toString();
    }
}
