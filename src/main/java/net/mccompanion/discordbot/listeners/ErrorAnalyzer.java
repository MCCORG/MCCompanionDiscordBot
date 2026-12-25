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

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import net.dv8tion.jda.api.EmbedBuilder;
import net.dv8tion.jda.api.entities.Message;
import net.dv8tion.jda.api.entities.MessageEmbed;
import net.dv8tion.jda.api.entities.User;
import net.dv8tion.jda.api.events.message.MessageReceivedEvent;
import net.dv8tion.jda.api.hooks.ListenerAdapter;
import net.sourceforge.tess4j.ITesseract;
import net.sourceforge.tess4j.Tesseract;
import net.sourceforge.tess4j.TesseractException;
import net.mccompanion.discordbot.storage.ServerSettings;
import net.mccompanion.discordbot.tags.IssueTag;
import net.mccompanion.discordbot.tags.TagsManager;
import net.mccompanion.discordbot.util.*;
import org.imgscalr.Scalr;
import pw.chew.chewbotcca.util.RestClient;

import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.*;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class ErrorAnalyzer extends ListenerAdapter {
    private final Map<Pattern, String> logUrlPatterns;
    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor();
    private final Cache<User, Integer> messageCache;

    public ErrorAnalyzer() {
        // Cache the last message sent by a user to avoid spamming them with images.
        this.messageCache = CacheBuilder.newBuilder()
                .expireAfterWrite(1, TimeUnit.MINUTES)
                .build();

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

        // Max amount of images for ocr, default set on 2; 3 images per message or 3 images per 3 messages within a minute.
        int maxImages = 2;
        // Check attachments
        for (ListIterator<Message.Attachment> it = event.getMessage().getAttachments().listIterator(); it.hasNext();) {
            // When index is higher than 2 break loop.
            if (it.nextIndex() > maxImages) {
                break;
            }

            Message.Attachment attachment = it.next();
            if (attachment.isImage()) {
                // Check if author sent an image
                Integer count = messageCache.getIfPresent(event.getAuthor());
                if (count == null) {
                    // If author has not sent an image put them in to cache.
                    messageCache.put(event.getAuthor(), 0);
                } else {
                    // Author has already sent an image, up the count.
                    messageCache.put(event.getAuthor(), count + 1);
                }
                // Author has sent too many images, ocr ignore.
                if (count != null && count >= maxImages) {
                    return;
                }

                EmbedBuilder embedBuilder = new EmbedBuilder();
                // run ocr in a new block-able thread.
                Runnable runnable = () -> {
                    try {
                        ITesseract tesseract = new Tesseract();
                        // setDatapath is needed even if we are not using it.
                        tesseract.setDatapath(PropertiesManager.getOCRPath());
                        embedBuilder.setTitle("Found errors in the image!");
                        embedBuilder.setColor(BotColors.FAILURE.getColor());
                        // scale img -> needed for IOS print screens.
                        BufferedImage bi = ImageIO.read(attachment.getProxy().download().get());
                        Dimension newMaxSize = new Dimension(2000,1400);
                        BufferedImage resizedImg = Scalr.resize(bi, Scalr.Method.BALANCED, newMaxSize.width, newMaxSize.height);
                        String textFromImage = tesseract.doOCR(resizedImg).replaceAll("[\"\\u201C\\u201D]", "");
                        // Reply first so an unset log channel can't stop it.
                        errorHandler(textFromImage, embedBuilder, event);
                        // Send ocr reading to logs channel.
                        ServerSettings.getLogChannel(event.getGuild()).sendMessageEmbeds(new EmbedBuilder()
                                .setTitle("OCR Reading")
                                .addField("Image link", "[Jump to Image](" + event.getJumpUrl() + ")", true)
                                .addField("Reading", BotHelpers.trim(textFromImage, MessageEmbed.VALUE_MAX_LENGTH), false)
                                .setFooter("ID: " + event.getAuthor().getId())
                                .setTimestamp(Instant.now())
                                .setColor(BotColors.NEUTRAL.getColor())
                                .build()).queue();
                    } catch (TesseractException | InterruptedException | IOException | ExecutionException e) {
                        handleLog(event, e.getMessage(), true);
                    }
                };
                EXECUTOR.submit(runnable);

            } else {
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

    private void errorHandler(String error, EmbedBuilder embedBuilder, MessageReceivedEvent event) {
        String filteredError = filterIssueForProcessing(error);

        int embedLength = embedBuilder.length();

        // Add any errors that aren't from stack traces first
        for (String issue : TagsManager.getIssueResponses().keySet()) {
            if (embedLength >= MessageEmbed.EMBED_MAX_LENGTH_BOT || embedBuilder.getFields().size() >= 25) {
                // cannot have more than 25 embed fields
                break;
            }

            if (containsIssue(filteredError, issue)) {
                IssueTag tag = TagsManager.getIssueResponses().get(issue);
                String title = BotHelpers.trim(tag.title(), MessageEmbed.TITLE_MAX_LENGTH);

                if (MessageHelper.similarFieldExists(embedBuilder.getFields(), title)) {
                    continue;
                }

                String fix = BotHelpers.trim(tag.content(), MessageEmbed.VALUE_MAX_LENGTH);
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
     * Checks if the text contains the issue key, without matching a numeric key
     * as a prefix of a longer number (e.g. "code-1" inside "code-13").
     */
    private static boolean containsIssue(String text, String key) {
        boolean endsWithDigit = !key.isEmpty() && Character.isDigit(key.charAt(key.length() - 1));
        int index = text.indexOf(key);
        while (index >= 0) {
            int end = index + key.length();
            if (!endsWithDigit || end >= text.length() || !Character.isDigit(text.charAt(end))) {
                return true;
            }
            index = text.indexOf(key, index + 1);
        }
        return false;
    }

    public static String filterIssueForProcessing(String issue) {
        return issue.trim().toLowerCase(Locale.ROOT)
                // Undo line wraps in images
                .replaceAll("\\s+", " ")
                .replace("\"", "").replace("'", "")
                // Weird aaahh quotes OCR detects sometimes
                .replace("‘", "").replace("’", "")
                .replace("“", "").replace("”", "");
    }
}
