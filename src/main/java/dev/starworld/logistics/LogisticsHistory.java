package dev.starworld.logistics;

import dev.starworld.persistence.WorldStore;
import java.io.IOException;
import java.io.StringReader;
import java.io.StringWriter;
import java.sql.SQLException;
import java.util.*;

/** Durable, sequence-addressed logistics order outcomes for history consumers. */
public final class LogisticsHistory {
  public record MaintenanceCommit(
      UUID authorityDomainId,
      long sequence,
      long committedAt,
      UUID nodeId,
      UUID cityId,
      UUID nationId,
      UUID sponsorCityId,
      long period,
      String actor,
      boolean paid,
      Map<String, Long> costs) {
    public MaintenanceCommit {
      Objects.requireNonNull(authorityDomainId);
      Objects.requireNonNull(nodeId);
      Objects.requireNonNull(cityId);
      Objects.requireNonNull(nationId);
      Objects.requireNonNull(sponsorCityId);
      Objects.requireNonNull(actor);
      costs = Collections.unmodifiableMap(new TreeMap<>(costs));
      if (sequence < 1 || committedAt < 0 || period < 0)
        throw new IllegalArgumentException("Invalid node maintenance history commit");
    }
  }

  public record MaintenancePage(UUID authorityDomainId, List<MaintenanceCommit> entries) {
    public MaintenancePage {
      Objects.requireNonNull(authorityDomainId);
      entries = List.copyOf(entries);
    }
  }

  public record MaintenanceHistoryPage(UUID authorityDomainId, List<MaintenanceCommit> entries) {
    public MaintenanceHistoryPage {
      Objects.requireNonNull(authorityDomainId);
      entries = List.copyOf(entries);
    }
  }

  public record Commit(
      UUID authorityDomainId,
      long sequence,
      long committedAt,
      UUID orderId,
      UUID routeId,
      UUID originCityId,
      UUID targetCityId,
      UUID originNationId,
      UUID targetNationId,
      String actor,
      String status,
      String kind,
      long period,
      int progress,
      int travel,
      Map<String, Long> offered,
      Map<String, Long> requested,
      String reason) {
    public Commit {
      Objects.requireNonNull(authorityDomainId);
      Objects.requireNonNull(orderId);
      Objects.requireNonNull(routeId);
      Objects.requireNonNull(originCityId);
      Objects.requireNonNull(targetCityId);
      Objects.requireNonNull(originNationId);
      Objects.requireNonNull(targetNationId);
      Objects.requireNonNull(actor);
      Objects.requireNonNull(status);
      Objects.requireNonNull(kind);
      Objects.requireNonNull(reason);
      offered = Collections.unmodifiableMap(new TreeMap<>(offered));
      requested = Collections.unmodifiableMap(new TreeMap<>(requested));
    }
  }

  public record Page(UUID authorityDomainId, List<Commit> entries) {
    public Page {
      Objects.requireNonNull(authorityDomainId);
      entries = List.copyOf(entries);
    }
  }

  private final WorldStore store;

  public LogisticsHistory(WorldStore store) throws SQLException {
    this.store = Objects.requireNonNull(store);
    store.tx(
        s -> {
          s.execute(
              "CREATE TABLE IF NOT EXISTS logistics_history_authority"
                  + " (id INTEGER PRIMARY KEY,domain TEXT NOT NULL)");
          s.execute(
              "INSERT OR IGNORE INTO logistics_history_authority(id,domain) VALUES(1,?)",
              UUID.randomUUID());
          s.execute(
              "CREATE TABLE IF NOT EXISTS logistics_history (sequence INTEGER PRIMARY KEY"
                  + " AUTOINCREMENT,committed_at INTEGER NOT NULL,order_id TEXT NOT NULL,route_id"
                  + " TEXT NOT NULL,origin_city TEXT NOT NULL,target_city TEXT NOT"
                  + " NULL,origin_nation TEXT NOT NULL,target_nation TEXT NOT NULL,actor TEXT NOT"
                  + " NULL,status TEXT NOT NULL,kind TEXT NOT NULL,period INTEGER NOT NULL,progress"
                  + " INTEGER NOT NULL,travel INTEGER NOT NULL,offered TEXT NOT NULL,requested TEXT"
                  + " NOT NULL,reason TEXT NOT NULL)");
          s.execute(
              "CREATE INDEX IF NOT EXISTS logistics_history_order_sequence ON"
                  + " logistics_history(order_id,sequence)");
          s.execute(
              "CREATE TABLE IF NOT EXISTS logistics_maintenance_authority"
                  + " (id INTEGER PRIMARY KEY,domain TEXT NOT NULL)");
          s.execute(
              "INSERT OR IGNORE INTO logistics_maintenance_authority(id,domain) VALUES(1,?)",
              UUID.randomUUID());
          s.execute(
              "CREATE TABLE IF NOT EXISTS logistics_maintenance_history (sequence INTEGER PRIMARY"
                  + " KEY AUTOINCREMENT,committed_at INTEGER NOT NULL,node TEXT NOT NULL,city TEXT"
                  + " NOT NULL,nation TEXT NOT NULL,sponsor TEXT NOT NULL ,period INTEGER NOT"
                  + " NULL,actor TEXT NOT NULL,paid INTEGER NOT NULL CHECK(paid IN (0,1)),costs"
                  + " TEXT NOT NULL,UNIQUE(node,sponsor,period))");
          s.execute(
              "CREATE INDEX IF NOT EXISTS logistics_maintenance_node_sequence ON"
                  + " logistics_maintenance_history(node,sequence)");
          return null;
        });
  }

  void appendMaintenance(
      LogisticsState.Node node,
      UUID sponsor,
      long period,
      String actor,
      boolean paid,
      Map<String, Long> costs)
      throws SQLException {
    store.execute(
        "INSERT INTO"
            + " logistics_maintenance_history(committed_at,node,city,nation,sponsor,period,actor,paid,costs)"
            + " VALUES(?,?,?,?,?,?,?,?,?)",
        System.currentTimeMillis(),
        node.id(),
        node.cityId(),
        node.nationId(),
        sponsor,
        period,
        actor,
        paid ? 1 : 0,
        encode(costs));
  }

  /** Reads contiguous maintenance commits across every node for independent history consumers. */
  public MaintenanceHistoryPage maintenanceHistoryAfter(long sequence, int limit)
      throws SQLException {
    if (sequence < 0 || limit < 1 || limit > 128)
      throw new IllegalArgumentException(
          "Node maintenance history page uses sequence>=0 and limit 1..128");
    return store.tx(
        s -> {
          UUID authority =
              s.query(
                      "SELECT domain FROM logistics_maintenance_authority WHERE id=1",
                      r -> UUID.fromString(r.getString(1)))
                  .getFirst();
          List<MaintenanceCommit> entries =
              s.query(
                  "SELECT * FROM logistics_maintenance_history WHERE sequence>? ORDER BY sequence"
                      + " LIMIT ?",
                  r ->
                      new MaintenanceCommit(
                          authority,
                          r.getLong("sequence"),
                          r.getLong("committed_at"),
                          UUID.fromString(r.getString("node")),
                          UUID.fromString(r.getString("city")),
                          UUID.fromString(r.getString("nation")),
                          UUID.fromString(r.getString("sponsor")),
                          r.getLong("period"),
                          r.getString("actor"),
                          r.getInt("paid") == 1,
                          decode(r.getString("costs"))),
                  sequence,
                  limit);
          return new MaintenanceHistoryPage(authority, entries);
        });
  }

  public MaintenancePage maintenanceAfter(UUID nodeId, long sequence, int limit)
      throws SQLException {
    Objects.requireNonNull(nodeId);
    if (sequence < 0 || limit < 1 || limit > 128)
      throw new IllegalArgumentException("Node maintenance page uses sequence>=0 and limit 1..128");
    return store.tx(
        s -> {
          UUID authority =
              s.query(
                      "SELECT domain FROM logistics_maintenance_authority WHERE id=1",
                      r -> UUID.fromString(r.getString(1)))
                  .getFirst();
          List<MaintenanceCommit> entries =
              s.query(
                  "SELECT * FROM logistics_maintenance_history WHERE node=? AND sequence>? ORDER BY"
                      + " sequence LIMIT ?",
                  r ->
                      new MaintenanceCommit(
                          authority,
                          r.getLong("sequence"),
                          r.getLong("committed_at"),
                          UUID.fromString(r.getString("node")),
                          UUID.fromString(r.getString("city")),
                          UUID.fromString(r.getString("nation")),
                          UUID.fromString(r.getString("sponsor")),
                          r.getLong("period"),
                          r.getString("actor"),
                          r.getInt("paid") == 1,
                          decode(r.getString("costs"))),
                  nodeId,
                  sequence,
                  limit);
          return new MaintenancePage(authority, entries);
        });
  }

  /** Called in the transaction that commits the corresponding logistics order outcome. */
  void append(LogisticsState.Order order, String actor, String kind, long period)
      throws SQLException {
    store.execute(
        "INSERT INTO"
            + " logistics_history(committed_at,order_id,route_id,origin_city,target_city,origin_nation,target_nation,actor,status,kind,period,progress,travel,offered,requested,reason)"
            + " VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
        System.currentTimeMillis(),
        order.id(),
        order.routeId(),
        order.originCity(),
        order.targetCity(),
        order.originNation(),
        order.targetNation(),
        actor,
        order.status().name(),
        kind,
        period,
        order.progressedPeriods(),
        order.travelPeriods(),
        encode(order.offered()),
        encode(order.requested()),
        order.reason());
  }

  /** Reads the next contiguous source page and stable authority domain in one transaction. */
  public Page after(long sequence, int limit) throws SQLException {
    if (sequence < 0 || limit < 1 || limit > 128)
      throw new IllegalArgumentException(
          "Logistics history page uses sequence>=0 and limit 1..128");
    return store.tx(
        s -> {
          UUID authority =
              s.query(
                      "SELECT domain FROM logistics_history_authority WHERE id=1",
                      r -> UUID.fromString(r.getString(1)))
                  .getFirst();
          List<Commit> entries =
              s.query(
                  "SELECT * FROM logistics_history WHERE sequence>? ORDER BY sequence LIMIT ?",
                  r ->
                      new Commit(
                          authority,
                          r.getLong("sequence"),
                          r.getLong("committed_at"),
                          UUID.fromString(r.getString("order_id")),
                          UUID.fromString(r.getString("route_id")),
                          UUID.fromString(r.getString("origin_city")),
                          UUID.fromString(r.getString("target_city")),
                          UUID.fromString(r.getString("origin_nation")),
                          UUID.fromString(r.getString("target_nation")),
                          r.getString("actor"),
                          r.getString("status"),
                          r.getString("kind"),
                          r.getLong("period"),
                          r.getInt("progress"),
                          r.getInt("travel"),
                          decode(r.getString("offered")),
                          decode(r.getString("requested")),
                          r.getString("reason")),
                  sequence,
                  limit);
          return new Page(authority, entries);
        });
  }

  /** Reads the complete ordered history retained for one logistics order. */
  public List<Commit> order(UUID orderId) throws SQLException {
    Objects.requireNonNull(orderId);
    return store.tx(
        s -> {
          UUID authority =
              s.query(
                      "SELECT domain FROM logistics_history_authority WHERE id=1",
                      r -> UUID.fromString(r.getString(1)))
                  .getFirst();
          return s.query(
              "SELECT * FROM logistics_history WHERE order_id=? ORDER BY sequence",
              r ->
                  new Commit(
                      authority,
                      r.getLong("sequence"),
                      r.getLong("committed_at"),
                      UUID.fromString(r.getString("order_id")),
                      UUID.fromString(r.getString("route_id")),
                      UUID.fromString(r.getString("origin_city")),
                      UUID.fromString(r.getString("target_city")),
                      UUID.fromString(r.getString("origin_nation")),
                      UUID.fromString(r.getString("target_nation")),
                      r.getString("actor"),
                      r.getString("status"),
                      r.getString("kind"),
                      r.getLong("period"),
                      r.getInt("progress"),
                      r.getInt("travel"),
                      decode(r.getString("offered")),
                      decode(r.getString("requested")),
                      r.getString("reason")),
              orderId);
        });
  }

  private static String encode(Map<String, Long> cargo) throws SQLException {
    Properties values = new Properties();
    cargo.forEach((item, amount) -> values.setProperty(item, Long.toString(amount)));
    StringWriter payload = new StringWriter();
    try {
      values.store(payload, null);
    } catch (IOException failure) {
      throw new SQLException("Logistics history cargo serialization", failure);
    }
    return payload.toString();
  }

  private static Map<String, Long> decode(String payload) throws SQLException {
    Properties values = new Properties();
    try {
      values.load(new StringReader(payload));
    } catch (IOException failure) {
      throw new SQLException("Logistics history cargo read", failure);
    }
    Map<String, Long> cargo = new TreeMap<>();
    for (String item : values.stringPropertyNames()) {
      try {
        cargo.put(item, Long.parseLong(values.getProperty(item)));
      } catch (NumberFormatException failure) {
        throw new SQLException("Invalid logistics history cargo amount", failure);
      }
    }
    return cargo;
  }
}
