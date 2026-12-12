package aisdlc.questions;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;

/** One grilling round: its number, when it opened, and whether it is a batch round. */
@JsonPropertyOrder({"n", "at", "batch"})
public class Round {
    public int n;
    public String at;
    public boolean batch;

    public Round() {
    }

    public Round(int n, String at, boolean batch) {
        this.n = n;
        this.at = at;
        this.batch = batch;
    }
}
