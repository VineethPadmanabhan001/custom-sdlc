package aisdlc.ui;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** A browser opener that records each address and opens nothing. It can be told to fail. */
public final class FakeBrowser implements BrowserOpener {

    private final List<String> opened = new CopyOnWriteArrayList<>();
    private volatile boolean failing;

    @Override
    public void open(String url) throws IOException {
        if (failing) {
            throw new IOException("no browser here");
        }
        opened.add(url);
    }

    public List<String> opened() {
        return List.copyOf(opened);
    }

    public String last() {
        return opened.isEmpty() ? null : opened.get(opened.size() - 1);
    }

    /** The token of the last address opened. */
    public String lastToken() {
        String url = last();
        return url == null ? null : url.substring(url.indexOf("?t=") + 3);
    }

    public void failing(boolean failing) {
        this.failing = failing;
    }
}
