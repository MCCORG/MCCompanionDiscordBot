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
import net.dv8tion.jda.api.events.message.MessageReceivedEvent;
import net.dv8tion.jda.api.hooks.ListenerAdapter;
import net.mccompanion.discordbot.MCCBot;
import net.mccompanion.discordbot.storage.ServerSettings;
import net.mccompanion.discordbot.tags.TagsManager;
import net.mccompanion.discordbot.util.BotColors;
import net.mccompanion.discordbot.util.BotHelpers;
import net.mccompanion.discordbot.util.MessageHelper;
import net.mccompanion.discordbot.util.PropertiesManager;
import net.sourceforge.tess4j.ITesseract;
import net.sourceforge.tess4j.Tesseract;
import net.sourceforge.tess4j.TesseractException;
import org.imgscalr.Scalr;
import org.jetbrains.annotations.NotNull;
import pw.chew.chewbotcca.util.RestClient;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class ErrorAnalyzer extends ListenerAdapter {
    // Max amount of images a user can have read per minute
    private static final int MAX_IMAGES = 3;
    private static final long IMAGE_WINDOW_MILLIS = TimeUnit.MINUTES.toMillis(1);
    // Skip images that would take too much memory to decode
    private static final long MAX_IMAGE_BYTES = 10 * 1024 * 1024;
    private static final long MAX_IMAGE_PIXELS = 25_000_000;

    // Images are read one at a time so OCR never blocks the bot
    private static final ExecutorService OCR_EXECUTOR = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "OCR");
        thread.setDaemon(true);
        return thread;
    });

    private final Map<Pattern, String> logUrlPatterns;
    private final Map<Long, Deque<Long>> recentImages = new HashMap<>();
    private final boolean ocrEnabled;

    public ErrorAnalyzer() {
        ocrEnabled = checkOcrPath();

        logUrlPatterns = new HashMap<>();

        // Log url patterns
        logUrlPatterns.put(Pattern.compile("hastebin\\.com/([0-9a-zA-Z]+)", Pattern.CASE_INSENSITIVE), "https://hastebin.com/raw/%s");
        logUrlPatterns.put(Pattern.compile("hasteb\\.in/([0-9a-zA-Z]+)", Pattern.CASE_INSENSITIVE), "https://hasteb.in/raw/%s");
        logUrlPatterns.put(Pattern.compile("mclo\\.gs/([0-9a-zA-Z]+)", Pattern.CASE_INSENSITIVE), "https://api.mclo.gs/1/raw/%s");
        logUrlPatterns.put(Pattern.compile("pastebin\\.com/([0-9a-zA-Z]+)", Pattern.CASE_INSENSITIVE), "https://pastebin.com/raw/%s");
        logUrlPatterns.put(Pattern.compile("gist\\.github\\.com/([0-9a-zA-Z]+)/([0-9a-zA-Z]+)", Pattern.CASE_INSENSITIVE), "https://gist.githubusercontent.com/%1$s/%2$s/raw/");
        logUrlPatterns.put(Pattern.compile("paste\\.shockbyte\\.com/([0-9a-zA-Z]+)", Pattern.CASE_INSENSITIVE), "https://paste.shockbyte.com/raw/%s");
        logUrlPatterns.put(Pattern.compile("pastie\\.io/([0-9a-zA-Z]+)", Pattern.CASE_INSENSITIVE), "https://pastie.io/raw/%s");
        logUrlPatterns.put(Pattern.compile("rentry\\.co/([0-9a-zA-Z]+)", Pattern.CASE_INSENSITIVE), "https://rentry.co/%s/raw");
        logUrlPatterns.put(Pattern.compile("pastebin.pl/view/([0-9a-zA-Z]+)", Pattern.CASE_INSENSITIVE), "https://pastebin.pl/view/raw/%s");
    }

    @Override
    public void onMessageReceived(MessageReceivedEvent event) {
        if (event.getAuthor().isBot()) return;

        // exclude certain channels.
        if (ServerSettings.shouldNotCheckError(event.getChannel())) {
            return;
        }

        // Check attachments
        for (Message.Attachment attachment : event.getMessage().getAttachments()) {
            if (attachment.isImage()) {
                if (ocrEnabled && canReadImage(attachment) && allowImage(event.getAuthor().getIdLong())) {
                    OCR_EXECUTOR.submit(() -> handleImage(event, attachment));
                }
                continue;
            }

            List<String> extensions;
            // Get the guild extensions and if not in a guild just use some defaults
            if (event.isFromGuild()) {
                extensions = ServerSettings.getList(event.getGuild().getIdLong(), "convert-extensions");
            } else {
                extensions = new ArrayList<>();
                extensions.add("txt");
                extensions.add("log");
                extensions.add("yml");
                extensions.add("0");
            }
            if (extensions.contains(attachment.getFileExtension())) {
                handleLog(event, RestClient.get(attachment.getUrl()).asString(), false);
            }
        }

        // Check the message for urls
        String rawContent = event.getMessage().getContentRaw();
        String url = null;
        for (Pattern regex : logUrlPatterns.keySet()) {
            Matcher matcher = regex.matcher(rawContent);

            if (!matcher.find()) {
                continue;
            }

            String[] groups = new String[matcher.groupCount()];
            for (int i = 0; i < matcher.groupCount(); i++) {
                groups[i] = matcher.group(i + 1);
                groups[i] = groups[i] == null ? "" : groups[i]; // Replace nulls with empty strings
            }

            url = String.format(logUrlPatterns.get(regex), (Object[]) groups);
            break;
        }

        String content;
        if (url == null) {
            content = rawContent;
        } else {
            // We didn't find a url so use the message content
            content = RestClient.get(url).asString();
        }

        handleLog(event, content, false);
    }

    /**
     * Check the configured tessdata folder is usable. Tesseract can crash the whole JVM if its data is missing,
     * so OCR stays off unless the English data is there.
     *
     * @return If OCR can be used
     */
    private static boolean checkOcrPath() {
        String path = PropertiesManager.getOCRPath();
        if (path == null || path.isBlank()) {
            MCCBot.LOGGER.info("OCR is disabled, set ocr-path in bot.properties to enable it");
            return false;
        }

        if (!Files.isReadable(Path.of(path.trim(), "eng.traineddata"))) {
            MCCBot.LOGGER.warn("OCR is disabled, could not find eng.traineddata in '{}'", path);
            return false;
        }

        MCCBot.LOGGER.info("OCR is enabled");
        return true;
    }

    private static boolean canReadImage(Message.Attachment attachment) {
        return attachment.getSize() <= MAX_IMAGE_BYTES
                && (long) attachment.getWidth() * attachment.getHeight() <= MAX_IMAGE_PIXELS;
    }

    /**
     * Check if a user is under the image limit, and count this image towards it if so
     *
     * @param userId The user who sent the image
     * @return If the image should be read
     */
    private synchronized boolean allowImage(long userId) {
        long cutoff = System.currentTimeMillis() - IMAGE_WINDOW_MILLIS;
        recentImages.values().removeIf(times -> {
            times.removeIf(time -> time <= cutoff);
            return times.isEmpty();
        });

        Deque<Long> times = recentImages.computeIfAbsent(userId, id -> new ArrayDeque<>());
        if (times.size() >= MAX_IMAGES) {
            return false;
        }

        times.add(System.currentTimeMillis());
        return true;
    }

    /**
     * Read the text from an image and output any errors
     *
     * @param event Message to respond to
     * @param attachment The image to check
     */
    private void handleImage(MessageReceivedEvent event, Message.Attachment attachment) {
        try {
            String text;
            try (InputStream stream = attachment.getProxy().download().get(30, TimeUnit.SECONDS)) {
                text = readImage(stream);
            }

            if (text.isBlank()) {
                return;
            }

            logReading(event, text);
            handleLog(event, text, false);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception | LinkageError e) {
            // LinkageError covers Tesseract not being installed
            MCCBot.LOGGER.warn("Failed to read image {}", event.getJumpUrl(), e);
        }
    }

    static String readImage(InputStream stream) throws IOException, TesseractException {
        BufferedImage image = ImageIO.read(stream);
        if (image == null) {
            throw new IOException("Unsupported image format");
        }

        ITesseract tesseract = new Tesseract();
        tesseract.setDatapath(PropertiesManager.getOCRPath().trim());
        // Bring screenshots to a similar size, needed for iOS
        String text = tesseract.doOCR(Scalr.resize(image, Scalr.Method.BALANCED, 2000, 1400));
        // Remove double quotes, OCR can read them as curly ones
        return text.replaceAll("[\"\u201C\u201D]", "");
    }

    /**
     * Send what was read to the log channel. Never stops the reply to the user if it fails.
     */
    private static void logReading(MessageReceivedEvent event, String text) {
        try {
            TextChannel channel = ServerSettings.getLogChannel(event.getGuild());
            if (channel == null) {
                return;
            }

            channel.sendMessageEmbeds(new EmbedBuilder()
                    .setTitle("OCR Reading")
                    .addField("Image link", "[Jump to Image](" + event.getJumpUrl() + ")", true)
                    .addField("Reading", BotHelpers.trim(text, MessageEmbed.VALUE_MAX_LENGTH), false)
                    .setFooter("ID: " + event.getAuthor().getId())
                    .setTimestamp(Instant.now())
                    .setColor(BotColors.NEUTRAL.getColor())
                    .build()).queue();
        } catch (RuntimeException e) {
            // The log channel is unset or the bot can't post in it
            MCCBot.LOGGER.debug("Could not log OCR reading", e);
        }
    }

    /**
     * Handle the log content and output any errors
     *
     * @param event Message to respond to
     * @param content The log to check
     */
    private void handleLog(MessageReceivedEvent event, String content, boolean error) {
        // Create the embed and format it
        EmbedBuilder embedBuilder = new EmbedBuilder();
        if (error) {
            embedBuilder.setColor(BotColors.FAILURE.getColor());
            embedBuilder.addField("Error","Something went wrong while reading the image.", false);
            embedBuilder.setDescription(content);
            event.getMessage().replyEmbeds(embedBuilder.build()).queue();
        } else {
            embedBuilder.setTitle("Issue found!");
            embedBuilder.setDescription("See below for details and possible fixes");
            embedBuilder.setColor(BotColors.FAILURE.getColor());
            errorHandler(content, embedBuilder, event);
        }
    }

    private void errorHandler(String error, @NotNull EmbedBuilder embedBuilder, MessageReceivedEvent event) {
        int embedLength = embedBuilder.length();
        String text = normalize(error);
        for (String issue : TagsManager.getIssueResponses().keySet()) {
            if (embedLength >= MessageEmbed.EMBED_MAX_LENGTH_BOT || embedBuilder.getFields().size() >= 25) {
                break;
            }

            if (containsIssue(text, normalize(issue))) {
                String title = BotHelpers.trim(issue, MessageEmbed.TITLE_MAX_LENGTH);

                if (MessageHelper.similarFieldExists(embedBuilder.getFields(), title)) {
                    continue;
                }

                String fix = BotHelpers.trim(TagsManager.getIssueResponses().get(issue), MessageEmbed.VALUE_MAX_LENGTH);
                embedBuilder.addField(title, fix, false);
                embedLength += title.length() + fix.length();
            }
        }

        if (!embedBuilder.getFields().isEmpty()) {
            MessageHelper.truncateFields(embedBuilder);
            event.getMessage().replyEmbeds(embedBuilder.build()).queue();
        }
    }

    /**
     * Lowercase the text and undo line wraps and odd dashes, which are common in text read from images
     */
    static String normalize(String text) {
        return text.toLowerCase(Locale.ROOT)
                .replaceAll("\\s*[-\u2010-\u2015]\\s*", "-")
                .replaceAll("\\s+", " ")
                .trim();
    }

    /**
     * Checks if the text contains the issue, without matching a number as the start of a longer one
     * (e.g. "InitialConnection-1" inside "InitialConnection-13").
     */
    static boolean containsIssue(String text, String issue) {
        if (issue.isEmpty()) {
            return false;
        }

        boolean endsWithDigit = Character.isDigit(issue.charAt(issue.length() - 1));
        int index = text.indexOf(issue);
        while (index >= 0) {
            int end = index + issue.length();
            if (!endsWithDigit || end >= text.length() || !Character.isDigit(text.charAt(end))) {
                return true;
            }
            index = text.indexOf(issue, index + 1);
        }
        return false;
    }
}
