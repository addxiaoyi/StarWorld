package dev.starworld.works;

import dev.starworld.persistence.WorldStore;
import java.io.IOException;
import java.io.StringReader;
import java.io.StringWriter;
import java.sql.SQLException;
import java.util.*;

/** Durable, sequence-addressed public works outcomes for history consumers. */
public final class PublicWorksHistory {
  public record Commit(
      UUID authorityDomainId,
      long sequence,
      UUID cityId,
      UUID nationId,
      UUID projectId,
      String actor,
      String kind,
      long period,
      String detail,
      long committedAt,
      Map<String, String> facts) {
    public Commit {
      Objects.requireNonNull(authorityDomainId);
      Objects.requireNonNull(cityId);
      Objects.requireNonNull(nationId);
      Objects.requireNonNull(projectId);
      Objects.requireNonNull(actor);
      Objects.requireNonNull(kind);
      Objects.requireNonNull(detail);
      facts = Map.copyOf(facts);
    }
  }

  public record Page(UUID authorityDomainId, List<Commit> entries) {
    public Page {
      Objects.requireNonNull(authorityDomainId);
      entries = List.copyOf(entries);
    }
  }

  private final WorldStore store;

  public PublicWorksHistory(WorldStore store) throws SQLException {
    this.store = Objects.requireNonNull(store);
    store.tx(
        s -> {
          s.execute(
              "CREATE TABLE IF NOT EXISTS public_works_event_authority"
                  + " (id INTEGER PRIMARY KEY,domain TEXT NOT NULL)");
          s.execute(
              "INSERT OR IGNORE INTO public_works_event_authority(id,domain) VALUES(1,?)",
              UUID.randomUUID());
          s.execute(
              "CREATE TABLE IF NOT EXISTS public_works_event (sequence INTEGER PRIMARY KEY"
                  + " AUTOINCREMENT,committed_at INTEGER NOT NULL,city TEXT NOT NULL,nation TEXT"
                  + " NOT NULL,project TEXT NOT NULL,actor TEXT NOT NULL,kind TEXT NOT NULL,period"
                  + " INTEGER NOT NULL,detail TEXT NOT NULL,facts TEXT NOT NULL)");
          s.execute(
              "CREATE INDEX IF NOT EXISTS public_works_event_project_kind_sequence ON"
                  + " public_works_event(project,kind,sequence)");
          return null;
        });
  }

  /** Called in the transaction that commits the corresponding physical work outcome. */
  void append(
      UUID city,
      UUID nation,
      UUID project,
      String actor,
      String kind,
      long period,
      String detail,
      Map<String, String> facts)
      throws SQLException {
    Properties values = new Properties();
    facts.forEach(values::setProperty);
    StringWriter payload = new StringWriter();
    try {
      values.store(payload, null);
    } catch (IOException failure) {
      throw new SQLException("Public works history serialization", failure);
    }
    store.execute(
        "INSERT INTO"
            + " public_works_event(committed_at,city,nation,project,actor,kind,period,detail,facts)"
            + " VALUES(?,?,?,?,?,?,?,?,?)",
        System.currentTimeMillis(),
        city,
        nation,
        project,
        actor,
        kind,
        period,
        detail,
        payload.toString());
  }

  /** Reads a contiguous source page and its authority domain in one storage transaction. */
  public Page after(long sequence, int limit) throws SQLException {
    if (sequence < 0 || limit < 1 || limit > 128)
      throw new IllegalArgumentException(
          "Public works history page uses sequence>=0 and limit 1..128");
    return store.tx(
        s -> {
          UUID authority =
              s.query(
                      "SELECT domain FROM public_works_event_authority WHERE id=1",
                      r -> UUID.fromString(r.getString(1)))
                  .getFirst();
          List<Commit> entries =
              s.query(
                  "SELECT * FROM public_works_event WHERE sequence>? ORDER BY sequence LIMIT ?",
                  r ->
                      new Commit(
                          authority,
                          r.getLong("sequence"),
                          UUID.fromString(r.getString("city")),
                          UUID.fromString(r.getString("nation")),
                          UUID.fromString(r.getString("project")),
                          r.getString("actor"),
                          r.getString("kind"),
                          r.getLong("period"),
                          r.getString("detail"),
                          r.getLong("committed_at"),
                          decode(r.getString("facts"))),
                  sequence,
                  limit);
          return new Page(authority, entries);
        });
  }

  /**
   * Returns the original committed completion event for one project, independent of display
   * history.
   */
  public Optional<Commit> completion(UUID projectId) throws SQLException {
    Objects.requireNonNull(projectId);
    return store.tx(
        s -> {
          UUID authority =
              s.query(
                      "SELECT domain FROM public_works_event_authority WHERE id=1",
                      r -> UUID.fromString(r.getString(1)))
                  .getFirst();
          return s
              .query(
                  "SELECT * FROM public_works_event WHERE project=? AND kind='completed'"
                      + " ORDER BY sequence LIMIT 1",
                  r ->
                      new Commit(
                          authority,
                          r.getLong("sequence"),
                          UUID.fromString(r.getString("city")),
                          UUID.fromString(r.getString("nation")),
                          UUID.fromString(r.getString("project")),
                          r.getString("actor"),
                          r.getString("kind"),
                          r.getLong("period"),
                          r.getString("detail"),
                          r.getLong("committed_at"),
                          decode(r.getString("facts"))),
                  projectId)
              .stream()
              .findFirst();
        });
  }

  /** Returns the original committed start event for one project, independent of display history. */
  public Optional<Commit> start(UUID projectId) throws SQLException {
    Objects.requireNonNull(projectId);
    return store.tx(
        s -> {
          UUID authority =
              s.query(
                      "SELECT domain FROM public_works_event_authority WHERE id=1",
                      r -> UUID.fromString(r.getString(1)))
                  .getFirst();
          return s
              .query(
                  "SELECT * FROM public_works_event WHERE project=? AND kind='started'"
                      + " ORDER BY sequence LIMIT 1",
                  r ->
                      new Commit(
                          authority,
                          r.getLong("sequence"),
                          UUID.fromString(r.getString("city")),
                          UUID.fromString(r.getString("nation")),
                          UUID.fromString(r.getString("project")),
                          r.getString("actor"),
                          r.getString("kind"),
                          r.getLong("period"),
                          r.getString("detail"),
                          r.getLong("committed_at"),
                          decode(r.getString("facts"))),
                  projectId)
              .stream()
              .findFirst();
        });
  }

  /** Returns committed paid operation periods for one project after the supplied source cursor. */
  public Page operationsAfter(
      UUID projectId, long sequence, long committedAfter, long committedThrough, int limit)
      throws SQLException {
    Objects.requireNonNull(projectId);
    if (sequence < 0
        || committedAfter < 0
        || committedThrough < committedAfter
        || limit < 1
        || limit > 128)
      throw new IllegalArgumentException("Invalid public works operation history request");
    return store.tx(
        s -> {
          UUID authority =
              s.query(
                      "SELECT domain FROM public_works_event_authority WHERE id=1",
                      r -> UUID.fromString(r.getString(1)))
                  .getFirst();
          List<Commit> entries =
              s.query(
                  "SELECT * FROM public_works_event WHERE project=? AND kind='operating'"
                      + " AND sequence>? AND committed_at>=? AND committed_at<=?"
                      + " ORDER BY sequence LIMIT ?",
                  r ->
                      new Commit(
                          authority,
                          r.getLong("sequence"),
                          UUID.fromString(r.getString("city")),
                          UUID.fromString(r.getString("nation")),
                          UUID.fromString(r.getString("project")),
                          r.getString("actor"),
                          r.getString("kind"),
                          r.getLong("period"),
                          r.getString("detail"),
                          r.getLong("committed_at"),
                          decode(r.getString("facts"))),
                  projectId,
                  sequence,
                  committedAfter,
                  committedThrough,
                  limit);
          return new Page(authority, entries);
        });
  }

  /** Returns committed construction steps, including the final completed step. */
  public Page constructionsAfter(
      UUID projectId, long sequence, long committedAfter, long committedThrough, int limit)
      throws SQLException {
    Objects.requireNonNull(projectId);
    if (sequence < 0
        || committedAfter < 0
        || committedThrough < committedAfter
        || limit < 1
        || limit > 128)
      throw new IllegalArgumentException("Invalid public works construction history request");
    return store.tx(
        s -> {
          UUID authority =
              s.query(
                      "SELECT domain FROM public_works_event_authority WHERE id=1",
                      r -> UUID.fromString(r.getString(1)))
                  .getFirst();
          List<Commit> entries =
              s.query(
                  "SELECT * FROM public_works_event WHERE project=?"
                      + " AND kind IN ('construction','completed') AND sequence>?"
                      + " AND committed_at>=? AND committed_at<=? ORDER BY sequence LIMIT ?",
                  r ->
                      new Commit(
                          authority,
                          r.getLong("sequence"),
                          UUID.fromString(r.getString("city")),
                          UUID.fromString(r.getString("nation")),
                          UUID.fromString(r.getString("project")),
                          r.getString("actor"),
                          r.getString("kind"),
                          r.getLong("period"),
                          r.getString("detail"),
                          r.getLong("committed_at"),
                          decode(r.getString("facts"))),
                  projectId,
                  sequence,
                  committedAfter,
                  committedThrough,
                  limit);
          return new Page(authority, entries);
        });
  }

  private static Map<String, String> decode(String payload) throws SQLException {
    Properties values = new Properties();
    try {
      values.load(new StringReader(payload));
    } catch (IOException failure) {
      throw new SQLException("Public works history read", failure);
    }
    Map<String, String> facts = new TreeMap<>();
    values.stringPropertyNames().forEach(key -> facts.put(key, values.getProperty(key)));
    return facts;
  }
}
