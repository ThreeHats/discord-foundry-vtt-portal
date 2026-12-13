package io.github.threehats.portal.test;

import net.dv8tion.jda.api.entities.MessageEmbed;

import java.util.List;
import java.util.stream.Collectors;

public class EmbedData {
    public String title;
    public String description;
    public Integer color;
    public List<FieldData> fields;

    public static EmbedData from(MessageEmbed embed) {
        EmbedData data = new EmbedData();
        data.title = embed.getTitle();
        data.description = embed.getDescription();
        data.color = embed.getColorRaw() & 0xFFFFFF;
        data.fields = embed.getFields().stream()
            .map(f -> new FieldData(f.getName(), f.getValue(), f.isInline()))
            .collect(Collectors.toList());
        return data;
    }
}
