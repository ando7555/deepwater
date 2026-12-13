package com.deepwater.savour;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.deepwater.common.ai.AiCalls;
import com.deepwater.savour.AiStylist.Extra;
import com.deepwater.savour.Savour.Category;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class OpenAiCompatibleStylistTest {
    private final OpenAiCompatibleStylist stylist = new OpenAiCompatibleStylist(
            "http://localhost:1",
            "k",
            "m",
            "Google",
            Duration.ofSeconds(1),
            JsonMapper.builder().build(),
            AiCalls.standalone());

    @Test
    void readsCleanJsonWithTypedExtras() {
        var looks = stylist.parse("""
                {"looks":[{"title":"Calm","itemIds":["a","b"],
                 "extras":[{"name":"white trainers","type":"SHOES","colour":"white"},"thin belt"],
                 "why":["Easy"],"tip":"Roll the sleeves."}]}""");
        assertThat(looks).hasSize(1);
        assertThat(looks.getFirst().itemIds()).containsExactly("a", "b");
        assertThat(looks.getFirst().extras())
                .containsExactly(new Extra("white trainers", Category.SHOES, "white"), Extra.of("thin belt"));
    }

    @Test
    void toleratesWhatFreeModelsSend() {
        // The live Gemini failure: prose with braces before the object, unquoted names, trailing commas.
        var looks = stylist.parse("""
                Sure! Here is {example} text first.
                ```json
                {looks: [{title: 'Rainy day', itemIds: ["coat", "jeans",], why: ["Dry"], tip: "Take a brolly {really}",},],}
                ```
                Hope this helps {:}""");
        assertThat(looks).hasSize(1);
        assertThat(looks.getFirst().title()).isEqualTo("Rainy day");
        assertThat(looks.getFirst().itemIds()).containsExactly("coat", "jeans");
        assertThat(looks.getFirst().tip()).isEqualTo("Take a brolly {really}");
    }

    @Test
    void unknownTypeIsKeptWithoutACategory() {
        var looks =
                stylist.parse("{\"looks\":[{\"itemIds\":[\"a\"],\"extras\":[{\"name\":\"hat\",\"type\":\"HAT\"}]}]}");
        assertThat(looks.getFirst().extras()).containsExactly(new Extra("hat", null, null));
    }

    @Test
    void noLooksIsAnError() {
        assertThatThrownBy(() -> stylist.parse("I cannot help with that.")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> stylist.parse("{\"looks\": [")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void closingBraceSkipsQuotedBraces() {
        assertThat(OpenAiCompatibleStylist.closingBrace("{\"a\":\"}\"}", 0)).isEqualTo(8);
        assertThat(OpenAiCompatibleStylist.closingBrace("{", 0)).isEqualTo(-1);
    }
}
