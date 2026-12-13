package aisdlc.ui;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/** O-72: rundll32 on Windows, through ProcessBuilder, the address as one argument. Nothing is started here. */
class BrowserOpenerTest {

    private static final String URL = "http://127.0.0.1:51234/launch?t=" + "a".repeat(64);

    @Test
    void windowsUsesRundll32WithTheAddressAsOneArgument() {
        assertThat(BrowserOpener.command(URL, "Windows 11"))
                .containsExactly("rundll32.exe", "url.dll,FileProtocolHandler", URL);
    }

    @Test
    void elsewhereOpenOrXdgOpen() {
        assertThat(BrowserOpener.command(URL, "Mac OS X")).containsExactly("open", URL);
        assertThat(BrowserOpener.command(URL, "Linux")).containsExactly("xdg-open", URL);
    }

    @Test
    void onlyTheLoopbackAddressIsOpened() {
        assertThatThrownBy(() -> BrowserOpener.command("http://example.com/", "Windows 11"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> BrowserOpener.command("file:///c:/x", "Linux"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
