/*
 * Copyright (c) 2026 GeyserMC. http://geysermc.org
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in
 * all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
 * THE SOFTWARE.
 *
 * @author GeyserMC
 * @link https://github.com/GeyserMC/GeyserDiscordBot
 */

package net.mccompanion.discordbot.listeners;

import net.dv8tion.jda.api.EmbedBuilder;
import net.dv8tion.jda.api.entities.Message;
import net.dv8tion.jda.api.entities.MessageEmbed;
import net.dv8tion.jda.api.entities.channel.concrete.TextChannel;
import net.dv8tion.jda.api.events.session.ReadyEvent;
import net.dv8tion.jda.api.hooks.ListenerAdapter;
import net.mccompanion.discordbot.MCCBot;
import net.mccompanion.discordbot.util.FeaturedServers;
import net.mccompanion.discordbot.util.PropertiesManager;
import org.jetbrains.annotations.NotNull;
import org.json.JSONArray;
import org.json.JSONObject;
import pw.chew.chewbotcca.util.RestClient;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public class StartListener extends ListenerAdapter {
    public static final String FEATURED_SERVERS_URL =
            "https://api.mccompanion.net/api/featured-servers";
    public static final String STATUS_URL = "https://api.mccompanion.net/api/servers/status";
    public static final String SERVER_PAGE_URL = "https://mccompanion.net/servers/";

    private static final AtomicBoolean SCHEDULE_STARTED = new AtomicBoolean(false);

    private volatile String lastKey = null;
    private volatile List<FeaturedServers> servers = new ArrayList<>();

    @Override
    public void onReady(@NotNull ReadyEvent event) {
        if (!SCHEDULE_STARTED.compareAndSet(false, true)) {
            return;
        }

        TextChannel channel = event.getJDA().getTextChannelById(PropertiesManager.getServerOfTheDayChannel());
        if (channel == null) {
            System.err.println("Channel not found!");
            return;
        }

        ScheduledExecutorService executor = MCCBot.getGeneralThreadPool();
        if (executor == null) {
            System.err.println("General thread pool is null!");
            return;
        }

        executor.scheduleAtFixedRate(() -> post(channel), 0, 5, TimeUnit.MINUTES);
    }

    private void post(TextChannel channel) {
        try {
            try {
                List<FeaturedServers> fetched = fetchFeaturedServers();
                if (!fetched.isEmpty()) {
                    this.servers = fetched;
                }
            } catch (Exception e) {
                e.printStackTrace();
            }

            List<FeaturedServers> local = this.servers;
            if (local.isEmpty()) return;

            long day = LocalDate.now(ZoneOffset.UTC).toEpochDay();
            FeaturedServers s = local.get((int) Math.floorMod(day, (long) local.size()));
            String url = SERVER_PAGE_URL + s.slug();
            String content = "🌟 **Server of the Day**\n" + url;
            MessageEmbed embed = embed(s, url);
            String key = content + "|" + embed.getColorRaw() + "|" + embed.getFields();

            List<Message> previous = channel.getHistory().retrievePast(50).complete().stream()
                    .filter(m -> m.getAuthor().getIdLong() == channel.getJDA().getSelfUser().getIdLong())
                    .toList();

            if (previous.isEmpty()) {
                channel.sendMessage(content).setEmbeds(embed).queue(m -> lastKey = key, Throwable::printStackTrace);
                return;
            }

            Message current = previous.get(0);
            previous.stream().skip(1).forEach(m -> m.delete().queue(null, Throwable::printStackTrace));

            if (key.equals(lastKey) && current.getContentRaw().equals(content)) {
                return;
            }

            current.editMessage(content).setEmbeds(embed).queue(m -> lastKey = key, Throwable::printStackTrace);
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private static MessageEmbed embed(FeaturedServers s, String url) {
        String address = s.address() + (s.port() != null && s.port() != 19132 ? ":" + s.port() : "");
        EmbedBuilder eb = new EmbedBuilder()
                .setAuthor("Server of the Day", url)
                .setTitle(s.name(), url)
                .addField("Address", "`" + address + "`", false)
                .setFooter("Live status · updates every 5 minutes");
        if (s.iconUrl() != null && !s.iconUrl().isBlank()) {
            eb.setThumbnail(s.iconUrl());
        }
        try {
            String query = "?host=" + URLEncoder.encode(s.address(), StandardCharsets.UTF_8)
                    + (s.port() != null ? "&port=" + s.port() : "");
            JSONObject body = RestClient.get(STATUS_URL + query).asJSONObject();
            boolean online = body.optBoolean("online", false);
            eb.setColor(online ? 0x2ECC71 : 0xE74C3C);
            eb.addField("Status", online ? "🟢 Online" : "🔴 Offline", true);
            if (online && !body.isNull("players")) {
                eb.addField("Players", body.getInt("players")
                        + (body.isNull("maxPlayers") ? "" : " / " + body.getInt("maxPlayers")), true);
            }
            if (online && !body.isNull("version")) {
                eb.addField("Version", body.optString("version"), true);
            }
        } catch (Exception e) {
            eb.setColor(0x95A5A6);
            eb.addField("Status", "Unknown", true);
        }
        return eb.build();
    }

    @NotNull
    public static List<FeaturedServers> fetchFeaturedServers() {
        JSONArray arr = RestClient.get(FEATURED_SERVERS_URL).asJSONObject().getJSONArray("servers");
        List<FeaturedServers> servers = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject obj = arr.getJSONObject(i);
            String slug = obj.optString("slug", "");
            if (slug.isBlank()) continue;
            servers.add(new FeaturedServers(
                    obj.getString("name"),
                    slug,
                    obj.optString("description", ""),
                    obj.optString("address", ""),
                    obj.optInt("port", 19132),
                    obj.optString("iconUrl", null),
                    obj.optString("websiteUrl", null)
            ));
        }
        return servers;
    }
}
