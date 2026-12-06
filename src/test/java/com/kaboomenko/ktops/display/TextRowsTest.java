package com.kaboomenko.ktops.display;

import com.kaboomenko.ktops.decor.DecorText;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TextRowsTest {

    private static Component mm(String s) {
        return MiniMessage.miniMessage().deserialize(s);
    }

    @Test
    void blankRowsAreSkippedButDecoratedSeparatorsKept() {
        assertTrue(TextRows.isBlank(Component.empty()));
        assertTrue(TextRows.isBlank(mm("   ")));
        assertTrue(TextRows.isBlank(mm("<gray>   ")));
        // разделитель из зачёркнутых/подчёркнутых пробелов виден
        assertFalse(TextRows.isBlank(mm("<dark_gray><st>                    </st>")));
        assertFalse(TextRows.isBlank(mm("<u>     </u>")));
        // после разбиения на строки стиль сохраняется
        Component footer = DecorText.splitLines(mm("<gold>Топ<newline><dark_gray><st>          </st>")).get(1);
        assertFalse(TextRows.isBlank(footer));
        assertFalse(TextRows.isBlank(mm("#1")));
    }
}
