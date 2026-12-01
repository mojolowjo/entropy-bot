package io.github.mojolowjo.entropybot.words;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The prompt and the schema are bench5.py's, byte for byte in meaning (model-request.json was written by bench5.py's own code). */
class WordModelTest {
    @Test
    void sameAsBench5() throws IOException {
        JsonObject want = JsonParser.parseString(Files.readString(Path.of("src/test/resources/words/v5/model-request.json"))).getAsJsonObject();
        List<String> ids = List.of("minecraft:coal", "minecraft:charcoal");
        var ctx = new WordRules.Ctx("i need coal", "Which coal?", ids);
        assertEquals(want.get("prompt").getAsString(), WordModel.prompt(ids, ctx, "the second one"));
        assertEquals(want.get("schema"), WordModel.schema(ids));
        assertEquals(WordModel.prompt(ids, ctx, "the second one"), WordModel.request(ids, ctx, "the second one").get("prompt").getAsString());
    }
}
