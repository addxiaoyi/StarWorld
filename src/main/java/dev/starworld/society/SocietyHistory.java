package dev.starworld.society;

import dev.starworld.persistence.WorldStore;
import java.io.IOException;
import java.io.StringReader;
import java.io.StringWriter;
import java.sql.SQLException;
import java.util.*;

/**
 * Frozen city outcomes share the population settlement transaction and remain readable by sequence.
 */
public final class SocietyHistory {
  public record Commit(
      UUID authorityDomainId,
      long sequence,
      long committedAt,
      UUID cityId,
      UUID nationId,
      long period,
      Map<String, String> facts) {
    public Commit {
      facts = Map.copyOf(facts);
    }
  }

  public record Page(UUID authorityDomainId, List<Commit> entries) {
    public Page {
      entries = List.copyOf(entries);
    }
  }

  private final WorldStore store;

  public SocietyHistory(WorldStore store) throws SQLException {
    this.store = store;
    store.tx(
        s -> {
          s.execute(
              "CREATE TABLE IF NOT EXISTS society_history_authority"
                  + " (id INTEGER PRIMARY KEY,domain TEXT NOT NULL)");
          s.execute(
              "INSERT OR IGNORE INTO society_history_authority(id,domain) VALUES(1,?)",
              UUID.randomUUID());
          s.execute(
              "CREATE TABLE IF NOT EXISTS society_history (sequence INTEGER PRIMARY KEY"
                  + " AUTOINCREMENT,committed_at INTEGER NOT NULL,city TEXT NOT NULL,nation TEXT"
                  + " NOT NULL,period INTEGER NOT NULL,facts TEXT NOT NULL,UNIQUE(city,period))");
          return null;
        });
  }

  /** Called from the city settlement while its database transaction owns the complete outcome. */
  void append(SocietyState.View view) throws SQLException {
    Map<String, String> facts = new TreeMap<>();
    facts.put("population", Long.toString(view.population()));
    facts.put("employed", Long.toString(view.employed()));
    facts.put("jobs", Long.toString(view.jobs()));
    facts.put("housing", Long.toString(view.housing()));
    facts.put("food.required", Long.toString(view.foodRequired()));
    facts.put("food.consumed", Long.toString(view.foodConsumed()));
    facts.put("food.feasts", Long.toString(view.foodServedByFeasts()));
    facts.put("satisfaction", Double.toString(view.satisfaction()));
    facts.put("attractiveness", Double.toString(view.attractiveness()));
    facts.put("at_war", Boolean.toString(view.atWar()));
    facts.put("tax.known", Boolean.toString(view.taxKnown()));
    facts.put("tax.pressure", Double.toString(view.taxPressure()));
    facts.put("net_migration", Long.toString(view.netMigration()));
    view.publicWorks().ifPresent(id -> facts.put("public_works", id));
    view.services().forEach((id, value) -> facts.put("service." + id, Double.toString(value)));
    view.demands().forEach((id, value) -> facts.put("demand." + id, Double.toString(value)));
    view.occupations()
        .forEach(
            (id, value) -> {
              facts.put("occupation." + id + ".jobs", Long.toString(value.jobs()));
              facts.put("occupation." + id + ".employed", Long.toString(value.employed()));
            });
    view.facilities()
        .forEach(
            value -> {
              facts.put(
                  "facility." + value.type() + ".maintained",
                  Long.toString(value.maintainedLevels()));
              facts.put(
                  "facility." + value.type() + ".productive",
                  Long.toString(value.productiveLevels()));
            });
    store.query(
        "SELECT source,target,residents FROM society_migration WHERE source=? AND period=?",
        r -> {
          facts.put("migration.from", r.getString(1));
          facts.put("migration.to", r.getString(2));
          facts.put("migration.residents", Long.toString(r.getLong(3)));
          return 0;
        },
        view.cityId(),
        view.period());
    Properties values = new Properties();
    facts.forEach(values::setProperty);
    StringWriter payload = new StringWriter();
    try {
      values.store(payload, null);
    } catch (IOException failure) {
      throw new SQLException("City society history serialization", failure);
    }
    store.execute(
        "INSERT INTO society_history(committed_at,city,nation,period,facts) VALUES(?,?,?,?,?)",
        System.currentTimeMillis(),
        view.cityId(),
        view.nationId(),
        view.period(),
        payload.toString());
  }

  /** A source page and its authority are read together; use from a storage consumer thread. */
  public Page after(long sequence, int limit) throws SQLException {
    if (sequence < 0 || limit < 1 || limit > 128)
      throw new IllegalArgumentException(
          "City society history page uses sequence>=0 and limit 1..128");
    return store.tx(
        s -> {
          UUID authority =
              s.query(
                      "SELECT domain FROM society_history_authority WHERE id=1",
                      r -> UUID.fromString(r.getString(1)))
                  .getFirst();
          List<Commit> entries =
              s.query(
                  "SELECT * FROM society_history WHERE sequence>? ORDER BY sequence LIMIT ?",
                  r ->
                      new Commit(
                          authority,
                          r.getLong("sequence"),
                          r.getLong("committed_at"),
                          UUID.fromString(r.getString("city")),
                          UUID.fromString(r.getString("nation")),
                          r.getLong("period"),
                          decode(r.getString("facts"))),
                  sequence,
                  limit);
          return new Page(authority, entries);
        });
  }

  private static Map<String, String> decode(String payload) throws SQLException {
    Properties values = new Properties();
    try {
      values.load(new StringReader(payload));
    } catch (IOException failure) {
      throw new SQLException("City society history read", failure);
    }
    Map<String, String> facts = new TreeMap<>();
    values.stringPropertyNames().forEach(key -> facts.put(key, values.getProperty(key)));
    return facts;
  }
}
