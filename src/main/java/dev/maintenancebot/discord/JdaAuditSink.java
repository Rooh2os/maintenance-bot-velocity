package dev.maintenancebot.discord;

import dev.maintenancebot.audit.AuditRecord;
import dev.maintenancebot.audit.AuditSink;
import dev.maintenancebot.bot.BotEmbed;
import dev.maintenancebot.bot.BotField;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.entities.channel.Channel;
import net.dv8tion.jda.api.entities.channel.middleman.MessageChannel;

/** Posts one audit embed per attempted mutating action to a configured Discord channel. */
public final class JdaAuditSink implements AuditSink {
  private static final int AUDIT_COLOR = 0xF0B010;
  private final Supplier<JDA> jdaSupplier;
  private final long channelId;

  public JdaAuditSink(Supplier<JDA> jdaSupplier, long channelId) {
    this.jdaSupplier = jdaSupplier;
    this.channelId = channelId;
  }

  @Override
  public void send(AuditRecord record) {
    JDA jda = jdaSupplier.get();
    if (jda == null) {
      throw new IllegalStateException("Discord bot is not ready for audit logging.");
    }
    Channel channel = jda.getChannelCache().getElementById(channelId);
    if (!(channel instanceof MessageChannel messageChannel)) {
      throw new IllegalStateException("Configured audit channel is unavailable.");
    }
    messageChannel.sendMessageEmbeds(JdaMessageMapper.toEmbed(toEmbed(record))).complete();
  }

  private static BotEmbed toEmbed(AuditRecord record) {
    List<BotField> fields = new ArrayList<>();
    fields.add(new BotField(
        "Actor",
        record.actorUsername() + " (" + record.actorId() + ")",
        true));
    fields.add(new BotField("Action", record.action(), true));
    if (record.detail() != null && !record.detail().isBlank()) {
      fields.add(new BotField("Detail", record.detail(), false));
    }
    fields.add(new BotField("Outcome", record.outcome(), false));
    if (!record.commands().isEmpty()) {
      fields.add(new BotField("Command(s)", String.join("\n", record.commands()), false));
    }
    Instant timestamp = record.timestamp();
    fields.add(new BotField(
        "Timestamp (UTC)",
        DateTimeFormatter.ISO_INSTANT.format(timestamp),
        false));
    return new BotEmbed(
        AUDIT_COLOR,
        "Maintenance audit — " + record.action(),
        null,
        fields,
        "Actor ID: " + record.actorId(),
        timestamp);
  }
}
