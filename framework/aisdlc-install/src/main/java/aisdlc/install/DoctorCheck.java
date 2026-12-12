package aisdlc.install;

import java.util.LinkedHashMap;
import java.util.Map;

/** One line of {@code doctor}: an ID, a status, what was checked and what was found. */
public record DoctorCheck(String id, Status status, String title, String detail) {

    /** {@code INFO} is for what cannot be judged here (O-45), not a problem. */
    public enum Status { OK, WARN, FAIL, INFO }

    public static DoctorCheck ok(String id, String title, String detail) {
        return new DoctorCheck(id, Status.OK, title, detail);
    }

    public static DoctorCheck warn(String id, String title, String detail) {
        return new DoctorCheck(id, Status.WARN, title, detail);
    }

    public static DoctorCheck fail(String id, String title, String detail) {
        return new DoctorCheck(id, Status.FAIL, title, detail);
    }

    public static DoctorCheck info(String id, String title, String detail) {
        return new DoctorCheck(id, Status.INFO, title, detail);
    }

    /** {@code OK    java  Java 17 or later: 17.0.9}. */
    public String line() {
        return String.format("%-5s %-18s %s%s", status, id, title, detail == null || detail.isBlank() ? "" : ": " + detail);
    }

    public Map<String, Object> toJson() {
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("id", id);
        o.put("status", status.name());
        o.put("title", title);
        o.put("detail", detail);
        return o;
    }
}
