package dev.starworld.persistence;

import dev.starworld.domain.Definitions;
import dev.starworld.domain.WorldState.*;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.*;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.*;
import java.util.*;
import java.util.function.Function;

/** One connection, serialized transactions. This database contains ONLY StarWorld extension state. */
public final class WorldStore implements AutoCloseable {
    public static final int MAX_CITY_REGIONS = 128;
    private static final int SCHEMA_VERSION = 4;

    private final Connection connection;
    private final long stockLimit;
    private final Path databasePath;
    public WorldStore(Path path, long stockLimit) throws Exception {
        this.stockLimit=stockLimit;
        this.databasePath=path.toAbsolutePath().normalize();
        Files.createDirectories(databasePath.getParent());
        Class.forName("org.sqlite.JDBC");
        connection=DriverManager.getConnection("jdbc:sqlite:"+databasePath);
        try {
            try (Statement s=connection.createStatement()) {
                try(ResultSet r=s.executeQuery("PRAGMA user_version")) { if(r.next() && r.getInt(1)>SCHEMA_VERSION) throw new SQLException("Database newer than this StarWorld version"); }
                s.execute("PRAGMA foreign_keys=ON"); s.execute("PRAGMA busy_timeout=5000");
                s.execute("PRAGMA journal_mode=WAL"); s.execute("PRAGMA synchronous=FULL");
            }
            migrate();
        }catch(Exception e){try{connection.close();}catch(SQLException close){e.addSuppressed(close);}throw e;}
    }
    private void migrate() throws SQLException {
        tx(c -> {
            execute("CREATE TABLE IF NOT EXISTS city_state (id TEXT PRIMARY KEY,nation TEXT NOT NULL,name TEXT NOT NULL,civilization TEXT NOT NULL DEFAULT 'agrarian',last_period INTEGER NOT NULL DEFAULT -1,last_report TEXT NOT NULL DEFAULT '',event_type TEXT,event_start INTEGER,event_end INTEGER,aftermath_end INTEGER)");
            execute("CREATE TABLE IF NOT EXISTS stock (city TEXT NOT NULL REFERENCES city_state(id),item TEXT NOT NULL,amount INTEGER NOT NULL CHECK(amount>=0),PRIMARY KEY(city,item))");
            execute("CREATE TABLE IF NOT EXISTS stock_provenance (id INTEGER PRIMARY KEY AUTOINCREMENT,city TEXT NOT NULL REFERENCES city_state(id),item TEXT NOT NULL,source_order TEXT,source_side TEXT NOT NULL,event_id TEXT,event_side TEXT,remaining INTEGER NOT NULL CHECK(remaining>=0),created_period INTEGER NOT NULL)");
            execute("CREATE INDEX IF NOT EXISTS stock_provenance_fifo ON stock_provenance(city,item,id)");
            execute("CREATE UNIQUE INDEX IF NOT EXISTS stock_provenance_event ON stock_provenance(city,item,event_id,event_side) WHERE event_id IS NOT NULL");
            execute("CREATE TABLE IF NOT EXISTS region (id TEXT PRIMARY KEY,terrain TEXT NOT NULL,last_regen INTEGER NOT NULL DEFAULT -1)");
            execute("CREATE TABLE IF NOT EXISTS nation_state (id TEXT PRIMARY KEY,civilization TEXT NOT NULL DEFAULT 'agrarian',changed_period INTEGER NOT NULL DEFAULT -1000000)");
            execute("CREATE TABLE IF NOT EXISTS reserve (region TEXT NOT NULL REFERENCES region(id),resource TEXT NOT NULL,amount INTEGER NOT NULL CHECK(amount>=0),PRIMARY KEY(region,resource))");
            execute("CREATE TABLE IF NOT EXISTS building (id TEXT PRIMARY KEY,city TEXT NOT NULL REFERENCES city_state(id),nation TEXT NOT NULL,type TEXT NOT NULL,world TEXT NOT NULL,world_name TEXT NOT NULL,x INTEGER,y INTEGER,z INTEGER,level INTEGER NOT NULL DEFAULT 1,UNIQUE(world,x,y,z))");
            execute("CREATE TABLE IF NOT EXISTS settlement (city TEXT NOT NULL REFERENCES city_state(id),period INTEGER NOT NULL,report TEXT NOT NULL,PRIMARY KEY(city,period))");
            execute("CREATE TABLE IF NOT EXISTS transfer (id TEXT PRIMARY KEY,player TEXT NOT NULL,city TEXT NOT NULL REFERENCES city_state(id),direction TEXT NOT NULL,item TEXT NOT NULL,amount INTEGER NOT NULL CHECK(amount>0),state TEXT NOT NULL,created INTEGER NOT NULL,decision TEXT)");
            execute("CREATE TABLE IF NOT EXISTS transfer_source (transfer TEXT NOT NULL REFERENCES transfer(id),ordinal INTEGER NOT NULL,source_order TEXT,item_count INTEGER NOT NULL CHECK(item_count>0),PRIMARY KEY(transfer,ordinal))");
            execute("CREATE TABLE IF NOT EXISTS audit (id INTEGER PRIMARY KEY AUTOINCREMENT,at INTEGER NOT NULL,actor TEXT NOT NULL,action TEXT NOT NULL)");
            execute("CREATE INDEX IF NOT EXISTS building_city ON building(city)");
            execute("CREATE INDEX IF NOT EXISTS building_city_nation ON building(city,nation,id)");
            execute("CREATE INDEX IF NOT EXISTS transfer_pending ON transfer(state)");
            execute("CREATE TABLE IF NOT EXISTS city_capacity(city TEXT PRIMARY KEY REFERENCES city_state(id),limit_per_item INTEGER NOT NULL CHECK(limit_per_item>=64))");
            execute("CREATE TABLE IF NOT EXISTS city_authority(city TEXT PRIMARY KEY REFERENCES city_state(id),active INTEGER NOT NULL CHECK(active IN (0,1)))");
            execute("INSERT OR IGNORE INTO city_authority(city,active) SELECT id,1 FROM city_state");
            execute("CREATE TABLE IF NOT EXISTS city_region(city TEXT NOT NULL REFERENCES city_state(id),nation TEXT NOT NULL,region TEXT NOT NULL REFERENCES region(id),world_name TEXT NOT NULL,PRIMARY KEY(city,nation,region))");
            execute("DROP INDEX IF EXISTS city_region_page");
            if(schemaVersion()<SCHEMA_VERSION){
                execute("INSERT OR IGNORE INTO city_region(city,nation,region,world_name) SELECT city,nation,world||':'||(x >> 4)||':'||(z >> 4),world_name FROM building");
                execute("PRAGMA user_version="+SCHEMA_VERSION);
            }
            reconcileStockProvenance();
            return null;
        });
    }
    @FunctionalInterface public interface Work<T> { T run(WorldStore store) throws Exception; }
    public synchronized <T> T tx(Work<T> work) throws SQLException {
        if(!connection.getAutoCommit()) { try { return work.run(this); } catch(Exception e) { throw sql(e); } }
        connection.setAutoCommit(false);
        try { T result=work.run(this); connection.commit(); return result; }
        catch(Throwable e) { try{connection.rollback();}catch(SQLException rollback){e.addSuppressed(rollback);}if(e instanceof Error error)throw error;throw sql((Exception)e); }
        finally { connection.setAutoCommit(true); }
    }
    private static SQLException sql(Exception e) { return e instanceof SQLException se ? se : new SQLException(e.getMessage(),e); }
    // SQLite ALTER TABLE with a validated CHECK can report a result set; callers need completion, not an update count.
    public synchronized void execute(String sql,Object... args) throws SQLException { try(PreparedStatement p=connection.prepareStatement(sql)) { bind(p,args); p.execute(); } }
    private static void bind(PreparedStatement p,Object[] args) throws SQLException { for(int i=0;i<args.length;i++) p.setObject(i+1,args[i] instanceof UUID ? args[i].toString():args[i]); }
    /** Internal extension repositories share this connection and the enclosing transaction. */
    @FunctionalInterface public interface Mapper<T> { T map(ResultSet r) throws SQLException; }
    public synchronized <T> List<T> query(String sql,Mapper<T> mapper,Object... args) throws SQLException {
        try(PreparedStatement p=connection.prepareStatement(sql)) { bind(p,args); try(ResultSet r=p.executeQuery()) { List<T> list=new ArrayList<>();while(r.next()) list.add(mapper.map(r));return list; } }
    }
    public synchronized void ensureCity(CoreCity city) throws SQLException {
        execute("INSERT OR IGNORE INTO nation_state(id) VALUES(?)",city.nationId());
        execute("INSERT INTO city_state(id,nation,name) VALUES(?,?,?) ON CONFLICT(id) DO UPDATE SET nation=excluded.nation,name=excluded.name",city.cityId(),city.nationId(),city.cityName());
        execute("UPDATE city_state SET civilization=(SELECT civilization FROM nation_state WHERE id=?) WHERE id=?",city.nationId(),city.cityId());
        execute("INSERT INTO city_authority(city,active) VALUES(?,1) ON CONFLICT(city) DO UPDATE SET active=1",city.cityId());
    }
    /** A missing/unavailable core city loses authority without deleting its historical state or goods. */
    public synchronized void invalidateCity(UUID city) throws SQLException { execute("UPDATE city_authority SET active=0 WHERE city=?",city); }
    public synchronized List<UUID> cities(int limit,int offset) throws SQLException { return query("SELECT id FROM city_state ORDER BY id LIMIT ? OFFSET ?",r->UUID.fromString(r.getString(1)),limit,offset); }
    public synchronized List<UUID> cities() throws SQLException { return query("SELECT id FROM city_state ORDER BY id",r->UUID.fromString(r.getString(1))); }
    public synchronized Optional<CityView> view(UUID id) throws SQLException {
        List<CityView> rows=query("SELECT * FROM city_state WHERE id=?",r->new CityView(id,UUID.fromString(r.getString("nation")),r.getString("name"),r.getString("civilization"),r.getLong("last_period"),Map.of(),List.of(),r.getString("event_type")==null ? null : new EventState(r.getString("event_type"),r.getLong("event_start"),r.getLong("event_end"),r.getLong("aftermath_end")),r.getString("last_report")),id);
        if(rows.isEmpty()) return Optional.empty(); CityView c=rows.getFirst();
        return Optional.of(new CityView(c.id(),c.nationId(),c.name(),c.civilization(),c.lastPeriod(),stock(id),buildings(id,c.nationId()),c.event(),c.lastReport()));
    }
    public synchronized Map<String,Long> stock(UUID city) throws SQLException {
        Map<String,Long> result=new TreeMap<>();query("SELECT item,amount FROM stock WHERE city=?",r->{ result.put(r.getString(1),r.getLong(2));return 0; },city);return result;
    }
    public synchronized void stock(UUID city,String item,long amount) throws SQLException {
        if(amount<0) throw new SQLException("Negative stock: "+item);
        long current=query("SELECT amount FROM stock WHERE city=? AND item=?",r->r.getLong(1),city,item).stream().findFirst().orElse(0L);
        if(amount>cityCapacity(city)&&amount>current)throw new SQLException("城市仓库容量不足: "+item);
        if(amount<current)consumeStockProvenance(city,item,current-amount);
        else if(amount>current)addStockProvenance(city,item,null,amount-current,"UNATTRIBUTED",-1);
        writeStock(city,item,amount);
    }
    public record StockSource(UUID sourceOrderId,long itemCount) {
        public StockSource { if(itemCount<1)throw new IllegalArgumentException("Invalid stock source amount"); }
    }
    /** Credits route cargo as a durable city-stock lot in the enclosing route transaction. */
    public synchronized void creditRouteStock(UUID city,String item,long amount,UUID order,String side,long period) throws SQLException {
        if(amount<1||period<0||!(side.equals("OFFERED")||side.equals("REQUESTED")))throw new IllegalArgumentException("Invalid route stock provenance");
        List<Long> previous=query("SELECT remaining FROM stock_provenance WHERE city=? AND item=? AND event_id=? AND event_side=?",r->r.getLong(1),city,item,order,side);
        if(!previous.isEmpty()) {
            long original=query("SELECT COALESCE(SUM(amount),0) FROM logistics_cargo WHERE order_id=? AND side=? AND item=?",r->r.getLong(1),order,side,item).getFirst();
            if(original!=amount)throw new SQLException("Conflicting route stock provenance: "+order);
            return;
        }
        long current=query("SELECT amount FROM stock WHERE city=? AND item=?",r->r.getLong(1),city,item).stream().findFirst().orElse(0L);
        long credited=Math.addExact(current,amount);
        if(credited>cityCapacity(city))throw new SQLException("城市仓库容量不足: "+item);
        writeStock(city,item,credited);
        addStockProvenance(city,item,order,amount,side,period,order,side);
    }
    /** Debits city stock and returns the durable route lots assigned to the withdrawal. */
    public synchronized List<StockSource> withdrawStock(UUID city,String item,long amount) throws SQLException {
        if(amount<1)throw new IllegalArgumentException("Invalid stock withdrawal");
        long current=query("SELECT amount FROM stock WHERE city=? AND item=?",r->r.getLong(1),city,item).stream().findFirst().orElse(0L);
        if(current<amount)throw new IllegalArgumentException("城市实物库存不足: "+item);
        List<StockSource> sources=consumeStockProvenance(city,item,amount);
        writeStock(city,item,current-amount);
        return sources;
    }
    /** Restores an earlier withdrawal with its original World route identities. */
    public synchronized void restoreStockSources(UUID city,String item,List<StockSource> sources) throws SQLException {
        long amount=0;
        for(StockSource source:sources)amount=Math.addExact(amount,source.itemCount());
        if(amount<1)throw new IllegalArgumentException("Invalid stock source restoration");
        long current=query("SELECT amount FROM stock WHERE city=? AND item=?",r->r.getLong(1),city,item).stream().findFirst().orElse(0L);
        writeStock(city,item,Math.addExact(current,amount));
        for(StockSource source:sources)addStockProvenance(city,item,source.sourceOrderId(),source.itemCount(),"RESTORE",-1,null,null);
    }
    private List<StockSource> consumeStockProvenance(UUID city,String item,long amount) throws SQLException {
        if(amount<1)return List.of();
        LinkedHashMap<UUID,Long> consumed=new LinkedHashMap<>();
        List<Object[]> rows=query("SELECT id,source_order,remaining FROM stock_provenance WHERE city=? AND item=? AND remaining>0 ORDER BY id",r->new Object[]{r.getLong("id"),r.getString("source_order"),r.getLong("remaining")},city,item);
        long remaining=amount;
        for(Object[] row:rows) {
            if(remaining==0)break;
            long take=Math.min(remaining,(long)row[2]);
            execute("UPDATE stock_provenance SET remaining=remaining-? WHERE id=?",take,row[0]);
            String sourceOrder=(String)row[1];
            UUID source=sourceOrder==null?null:UUID.fromString(sourceOrder);
            consumed.merge(source,take,Math::addExact);
            remaining-=take;
        }
        if(remaining>0)consumed.merge(null,remaining,Math::addExact);
        return consumed.entrySet().stream().map(entry->new StockSource(entry.getKey(),entry.getValue())).toList();
    }
    private void writeStock(UUID city,String item,long amount) throws SQLException {
        execute("INSERT INTO stock(city,item,amount) VALUES(?,?,?) ON CONFLICT(city,item) DO UPDATE SET amount=excluded.amount",city,item,amount);
    }
    private void addStockProvenance(UUID city,String item,UUID order,long amount,String side,long period) throws SQLException {
        if(amount<1)return;
        addStockProvenance(city,item,order,amount,side,period,null,null);
    }
    private void addStockProvenance(UUID city,String item,UUID order,long amount,String side,long period,UUID eventId,String eventSide) throws SQLException {
        if(amount<1)return;
        execute("INSERT INTO stock_provenance(city,item,source_order,source_side,event_id,event_side,remaining,created_period) VALUES(?,?,?,?,?,?,?,?)",city,item,order,side,eventId,eventSide,amount,period);
    }
    private void reconcileStockProvenance() throws SQLException {
        for(Object[] row:query("SELECT s.city,s.item,s.amount,COALESCE(SUM(p.remaining),0) AS tracked FROM stock s JOIN stock_provenance p ON p.city=s.city AND p.item=s.item GROUP BY s.city,s.item HAVING COALESCE(SUM(p.remaining),0)>s.amount",r->new Object[]{UUID.fromString(r.getString("city")),r.getString("item"),r.getLong("amount")})) {
            UUID city=(UUID)row[0];
            String item=(String)row[1];
            long amount=(long)row[2];
            execute("UPDATE stock_provenance SET remaining=0 WHERE city=? AND item=?",city,item);
            addStockProvenance(city,item,null,amount,"UNATTRIBUTED",-1);
        }
        for(Object[] row:query("SELECT s.city,s.item,s.amount-COALESCE(SUM(p.remaining),0) AS missing FROM stock s LEFT JOIN stock_provenance p ON p.city=s.city AND p.item=s.item GROUP BY s.city,s.item HAVING missing>0",r->new Object[]{UUID.fromString(r.getString("city")),r.getString("item"),r.getLong("missing")}))
            addStockProvenance((UUID)row[0],(String)row[1],null,(long)row[2],"UNATTRIBUTED",-1);
    }
    public synchronized long cityCapacity(UUID city)throws SQLException{return Math.min(stockLimit,query("SELECT limit_per_item FROM city_capacity WHERE city=?",r->r.getLong(1),city).stream().findFirst().orElse(stockLimit));}
    public synchronized void cityCapacity(UUID city,long limit)throws SQLException{if(limit<64||limit>stockLimit)throw new IllegalArgumentException("Invalid city capacity");execute("INSERT INTO city_capacity(city,limit_per_item) VALUES(?,?) ON CONFLICT(city) DO UPDATE SET limit_per_item=excluded.limit_per_item",city,limit);}
    public synchronized List<Building> buildings(UUID city) throws SQLException { return query("SELECT * FROM building WHERE city=? ORDER BY id",this::building,city); }
    private List<Building> buildings(UUID city,UUID nation) throws SQLException { return query("SELECT * FROM building WHERE city=? AND nation=? ORDER BY id",this::building,city,nation); }
    private Building building(ResultSet r) throws SQLException { return new Building(UUID.fromString(r.getString("id")),UUID.fromString(r.getString("city")),UUID.fromString(r.getString("nation")),r.getString("type"),new Site(UUID.fromString(r.getString("world")),r.getString("world_name"),r.getInt("x"),r.getInt("y"),r.getInt("z")),r.getInt("level")); }
    public synchronized void addBuilding(Building b,String terrain,Definitions definitions) throws SQLException {
        tx(s->{
            requireActiveNation(b.cityId(),b.nationId());
            List<Building> current=buildings(b.cityId(),b.nationId());
            if(current.size()>=definitions.maxBuildingsPerCity()) throw new IllegalArgumentException("城市设施已达上限");
            if(current.stream().anyMatch(x->x.site().regionKey().equals(b.site().regionKey()) && x.type().equals(b.type()))) throw new IllegalArgumentException("每区块同类设施限一座");
            requireCityRegionSlot(b.cityId(),b.nationId(),b.site().regionKey());
            Definitions.Terrain t=Objects.requireNonNull(definitions.terrains().get(terrain),"Unknown terrain");
            execute("INSERT OR IGNORE INTO region(id,terrain) VALUES(?,?)",b.site().regionKey(),terrain);
            // Only initialize reserves when region is first seen; unregistering/re-registering never refills it.
            for(var e:t.reserves().entrySet()) execute("INSERT OR IGNORE INTO reserve(region,resource,amount) VALUES(?,?,?)",b.site().regionKey(),e.getKey(),e.getValue());
            execute("INSERT OR IGNORE INTO city_region(city,nation,region,world_name) VALUES(?,?,?,?)",b.cityId(),b.nationId(),b.site().regionKey(),b.site().worldName());
            execute("INSERT INTO building(id,city,nation,type,world,world_name,x,y,z,level) VALUES(?,?,?,?,?,?,?,?,?,?)",b.id(),b.cityId(),b.nationId(),b.type(),b.site().worldId(),b.site().worldName(),b.site().x(),b.site().y(),b.site().z(),b.level());
            audit("system","REGISTER "+b.id()+" "+b.cityId()+" "+b.type());return null;
        });
    }
    public synchronized boolean surveyRegion(CoreCity city,Site site,String terrain,Definitions definitions,String actor)throws SQLException {
        Objects.requireNonNull(city);Objects.requireNonNull(site);Objects.requireNonNull(actor);
        Definitions.Terrain definition=Optional.ofNullable(definitions.terrains().get(terrain)).orElseThrow(()->new IllegalArgumentException("Unknown terrain "+terrain));
        return tx(s->{
            requireActiveNation(city.cityId(),city.nationId());
            String region=site.regionKey();
            if(!query("SELECT 1 FROM city_region WHERE city=? AND nation=? AND region=?",r->1,city.cityId(),city.nationId(),region).isEmpty())return false;
            requireCityRegionSlot(city.cityId(),city.nationId(),region);
            long paper=query("SELECT amount FROM stock WHERE city=? AND item='minecraft:paper'",r->r.getLong(1),city.cityId()).stream().findFirst().orElse(0L);
            if(paper<8)throw new IllegalArgumentException("城市仓库需要8张纸才能勘探");
            stock(city.cityId(),"minecraft:paper",paper-8);
            execute("INSERT OR IGNORE INTO region(id,terrain) VALUES(?,?)",region,terrain);
            for(var entry:definition.reserves().entrySet())execute("INSERT OR IGNORE INTO reserve(region,resource,amount) VALUES(?,?,?)",region,entry.getKey(),entry.getValue());
            execute("INSERT INTO city_region(city,nation,region,world_name) VALUES(?,?,?,?)",city.cityId(),city.nationId(),region,site.worldName());
            audit(actor,"SURVEY "+city.cityId()+" "+region+" "+terrain);
            return true;
        });
    }
    private void requireActiveNation(UUID city,UUID nation)throws SQLException {
        if(query("SELECT 1 FROM city_state c JOIN city_authority a ON a.city=c.id WHERE c.id=? AND c.nation=? AND a.active=1",r->1,city,nation).isEmpty())
            throw new IllegalArgumentException("城市归属或有效状态已变化，请刷新 StarCore 状态");
    }
    private void requireCityRegionSlot(UUID city,UUID nation,String region)throws SQLException {
        if(!query("SELECT 1 FROM city_region WHERE city=? AND nation=? AND region=?",r->1,city,nation,region).isEmpty())return;
        int count=query("SELECT COUNT(*) FROM city_region WHERE city=? AND nation=?",r->r.getInt(1),city,nation).getFirst();
        if(count>=MAX_CITY_REGIONS)throw new IllegalArgumentException("本城地图册已达到128个地区上限");
    }
    public synchronized void removeBuilding(UUID city,UUID building) throws SQLException {
        tx(s->{
            UUID nation=query("SELECT nation FROM city_state WHERE id=?",r->UUID.fromString(r.getString(1)),city)
                    .stream().findFirst().orElseThrow(()->new IllegalArgumentException("城市尚未登记"));
            if(buildings(city,nation).stream().noneMatch(candidate->candidate.id().equals(building)))
                throw new IllegalArgumentException("设施不属于城市的当前国家");
            execute("DELETE FROM building WHERE city=? AND nation=? AND id=?",city,nation,building);
            return null;
        });
    }
    public synchronized Region region(String id) throws SQLException {
        List<String> type=query("SELECT terrain FROM region WHERE id=?",r->r.getString(1),id); if(type.isEmpty()) throw new SQLException("Unknown region");
        Map<String,Long> reserves=new HashMap<>();query("SELECT resource,amount FROM reserve WHERE region=?",r->{reserves.put(r.getString(1),r.getLong(2));return 0;},id);
        return new Region(id,type.getFirst(),reserves);
    }
    public synchronized void reserve(String region,String resource,long amount) throws SQLException { if(amount<0) throw new SQLException("Negative reserve");execute("UPDATE reserve SET amount=? WHERE region=? AND resource=?",amount,region,resource); }
    public synchronized void regenerate(String region,long period,Definitions.Terrain terrain) throws SQLException {
        List<Long> previous=query("SELECT last_regen FROM region WHERE id=?",r->r.getLong(1),region);
        if(previous.isEmpty() || previous.getFirst()>=period)return;
        for(var e:terrain.regeneration().entrySet()) execute("UPDATE reserve SET amount=MIN(?,amount+?) WHERE region=? AND resource=?",terrain.reserves().get(e.getKey()),e.getValue(),region,e.getKey());
        execute("UPDATE region SET last_regen=? WHERE id=?",period,region);
    }
    public synchronized void civilization(UUID city,String civilization,long period) throws SQLException {
        tx(s->{ CityView c=view(city).orElseThrow();
            long previous=query("SELECT changed_period FROM nation_state WHERE id=?",r->r.getLong(1),c.nationId()).getFirst();
            if(period-previous<6)throw new IllegalArgumentException("文明转型冷却为六个生产周期");
            execute("UPDATE nation_state SET civilization=?,changed_period=? WHERE id=?",civilization,period,c.nationId());
            execute("UPDATE city_state SET civilization=? WHERE nation=?",civilization,c.nationId());return null; });
    }
    public synchronized void upgrade(UUID city,UUID id) throws SQLException {
        tx(s->{UUID nation=query("SELECT nation FROM city_state WHERE id=?",r->UUID.fromString(r.getString(1)),city)
                    .stream().findFirst().orElseThrow(()->new IllegalArgumentException("城市尚未登记"));
            Building b=buildings(city,nation).stream().filter(x->x.id().equals(id)).findFirst().orElseThrow();
            if(b.level()>=3)throw new IllegalArgumentException("设施已达三级");Map<String,Long> stock=stock(city);
            long planks=16L*b.level(),iron=4L*b.level();if(stock.getOrDefault("minecraft:oak_planks",0L)<planks || stock.getOrDefault("minecraft:iron_ingot",0L)<iron)throw new IllegalArgumentException("升级需要橡木板 "+planks+"、铁锭 "+iron);
            stock(city,"minecraft:oak_planks",stock.get("minecraft:oak_planks")-planks);stock(city,"minecraft:iron_ingot",stock.get("minecraft:iron_ingot")-iron);
            execute("UPDATE building SET level=level+1 WHERE id=? AND city=?",id,city);return null;});
    }
    public synchronized void event(UUID city,EventState event) throws SQLException {
        if(event==null) execute("UPDATE city_state SET event_type=NULL,event_start=NULL,event_end=NULL,aftermath_end=NULL WHERE id=?",city);
        else execute("UPDATE city_state SET event_type=?,event_start=?,event_end=?,aftermath_end=? WHERE id=?",event.type(),event.startPeriod(),event.endPeriod(),event.aftermathEndPeriod(),city);
    }
    public synchronized boolean settled(UUID city,long period) throws SQLException { return !query("SELECT 1 FROM settlement WHERE city=? AND period=?",r->1,city,period).isEmpty(); }
    public synchronized void finish(UUID city,long period,String report) throws SQLException {
        execute("INSERT INTO settlement(city,period,report) VALUES(?,?,?)",city,period,report);
        execute("UPDATE city_state SET last_period=?,last_report=? WHERE id=?",period,report,city);
        execute("DELETE FROM settlement WHERE city=? AND period<?",city,period-1000);
    }
    public synchronized Transfer prepareTransfer(UUID player,UUID city,String direction,String item,int amount) throws SQLException {
        if(amount<1 || amount>2304 || !(direction.equals("DEPOSIT") || direction.equals("WITHDRAW"))) throw new IllegalArgumentException("Invalid transfer");
        return tx(s->{
            if(!query("SELECT id FROM transfer WHERE player=? AND state='PREPARED'",r->r.getString(1),player).isEmpty()) throw new IllegalArgumentException("存在未核对的物品操作，请联系管理员");
            long current=stock(city).getOrDefault(item,0L);
            if(direction.equals("WITHDRAW")) { if(current<amount) throw new IllegalArgumentException("库存不足"); }
            else if(current+amount>cityCapacity(city)) throw new IllegalArgumentException("仓库容量不足");
            Transfer t=new Transfer(UUID.randomUUID(),player,city,direction,item,amount,"PREPARED");
            execute("INSERT INTO transfer(id,player,city,direction,item,amount,state,created) VALUES(?,?,?,?,?,?,?,?)",t.id(),player,city,direction,item,amount,t.state(),System.currentTimeMillis());
            if(direction.equals("WITHDRAW")) {
                int ordinal=0;
                for(StockSource source:withdrawStock(city,item,amount))
                    execute("INSERT INTO transfer_source(transfer,ordinal,source_order,item_count) VALUES(?,?,?,?)",t.id(),ordinal++,source.sourceOrderId(),source.itemCount());
            }
            return t;
        });
    }
    public synchronized Optional<Transfer> transfer(UUID id) throws SQLException { return query("SELECT * FROM transfer WHERE id=?",r->new Transfer(UUID.fromString(r.getString("id")),UUID.fromString(r.getString("player")),UUID.fromString(r.getString("city")),r.getString("direction"),r.getString("item"),r.getInt("amount"),r.getString("state")),id).stream().findFirst(); }
    public synchronized List<Transfer> pending() throws SQLException { return query("SELECT * FROM transfer WHERE state='PREPARED' ORDER BY created LIMIT 100",r->new Transfer(UUID.fromString(r.getString("id")),UUID.fromString(r.getString("player")),UUID.fromString(r.getString("city")),r.getString("direction"),r.getString("item"),r.getInt("amount"),r.getString("state"))); }
    /** Call only AFTER deposit removal or BEFORE withdrawal delivery. Never automatically replay PREPARED. */
    public synchronized void completeTransfer(UUID id) throws SQLException {
        tx(s->{ Transfer t=transfer(id).orElseThrow(); if(!t.state().equals("PREPARED")) throw new IllegalStateException("Transfer already resolved");
            if(t.direction().equals("DEPOSIT")) stock(t.cityId(),t.item(),Math.addExact(stock(t.cityId()).getOrDefault(t.item(),0L),t.amount()));
            execute("UPDATE transfer SET state='COMPLETED',decision='runtime' WHERE id=? AND state='PREPARED'",id);return null; });
    }
    /** Explicit administrator decision: credit a deposit/restore a withdrawal, or acknowledge without credit. */
    public synchronized void resolveTransfer(UUID id,boolean credit,String actor) throws SQLException {
        tx(s->{ Transfer t=transfer(id).orElseThrow(); if(!t.state().equals("PREPARED")) throw new IllegalStateException("Transfer already resolved");
            if(credit) restoreTransferCredit(t);
            execute("UPDATE transfer SET state='RESOLVED',decision=? WHERE id=?",actor+":"+credit,id);audit(actor,"RESOLVE "+id+" credit="+credit);return null; });
    }
    public synchronized void cancelUntouchedTransfer(UUID id) throws SQLException {
        tx(s->{Transfer t=transfer(id).orElseThrow();if(!t.state().equals("PREPARED"))throw new IllegalStateException("Transfer already resolved");
            if(t.direction().equals("WITHDRAW"))restoreTransferCredit(t);
            execute("UPDATE transfer SET state='CANCELLED',decision='no inventory mutation' WHERE id=?",id);return null;});
    }
    public synchronized void audit(String actor,String action) throws SQLException { execute("INSERT INTO audit(at,actor,action) VALUES(?,?,?)",System.currentTimeMillis(),actor,action); }
    /** A journaled refund restores existing goods even if capacity fell while they were reserved. */
    private void restoreTransferCredit(Transfer t)throws SQLException{
        List<StockSource> sources=query("SELECT source_order,item_count FROM transfer_source WHERE transfer=? ORDER BY ordinal",r->new StockSource(r.getString("source_order")==null?null:UUID.fromString(r.getString("source_order")),r.getLong("item_count")),t.id());
        if(sources.isEmpty())sources=List.of(new StockSource(null,t.amount()));
        restoreStockSources(t.cityId(),t.item(),sources);
    }
    public synchronized int schemaVersion() throws SQLException { return query("PRAGMA user_version",r->r.getInt(1)).getFirst(); }
    /**
     * Creates a consistent SQLite snapshot while this serialized connection is live.
     * VACUUM INTO reads the committed WAL state without copying a hot .db file.
     * The temporary snapshot is verified before an atomic replacement of the target.
     */
    public record Backup(Path path,long bytes,String sha256,int schemaVersion,String integrity) {}
    public synchronized Backup backup(Path destination) throws SQLException {
        Objects.requireNonNull(destination,"destination");
        if(!connection.getAutoCommit())throw new IllegalStateException("Online backup cannot run inside an active transaction");
        Path target=destination.toAbsolutePath().normalize();
        try {
            Path parent=Objects.requireNonNull(target.getParent(),"Backup target needs a parent");
            Files.createDirectories(parent);
            target=parent.toRealPath().resolve(target.getFileName());
            rejectActiveDatabaseTarget(target);
            if(Files.isSymbolicLink(target))throw new IllegalArgumentException("Backup target cannot be a symbolic link");
            if(Files.exists(target,LinkOption.NOFOLLOW_LINKS)&&!Files.isRegularFile(target,LinkOption.NOFOLLOW_LINKS))throw new IllegalArgumentException("Backup target must be an ordinary file");
            int sourceVersion=readUserVersion(connection);
            if(sourceVersion!=SCHEMA_VERSION)throw new SQLException("Online backup requires the current StarWorld schema "+SCHEMA_VERSION);
            Path temporary=Files.createTempFile(target.getParent(),".starworld-backup-", ".db.tmp");
            try {
                Files.deleteIfExists(temporary);
                String escaped=temporary.toString().replace("'","''");
                try(Statement statement=connection.createStatement()) { statement.execute("VACUUM INTO '"+escaped+"'"); }
                if(!Files.isRegularFile(temporary)||Files.size(temporary)==0)throw new SQLException("SQLite backup produced no file");
                String integrity;int version;
                try(Connection verify=DriverManager.getConnection("jdbc:sqlite:"+temporary.toAbsolutePath())) {
                    try(Statement statement=verify.createStatement();ResultSet result=statement.executeQuery("PRAGMA quick_check")){if(!result.next())throw new SQLException("SQLite backup quick_check returned no row");integrity=result.getString(1);if(!"ok".equalsIgnoreCase(integrity)||result.next())throw new SQLException("SQLite backup integrity check failed");}
                    version=readUserVersion(verify);if(version!=sourceVersion)throw new SQLException("SQLite backup schema differs from the current database");
                }
                String digest=sha256(temporary);long bytes=Files.size(temporary);
                // No weaker fallback: a filesystem without atomic replacement fails closed.
                Files.move(temporary,target,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
                return new Backup(target,bytes,digest,version,integrity);
            } finally { Files.deleteIfExists(temporary); }
        } catch(IOException|SQLException failure){throw failure instanceof SQLException sql?sql:new SQLException("SQLite backup failed",failure);}
    }
    /** The player-facing entry point cannot redirect backups through a linked directory. */
    public synchronized Backup backupInPluginDirectory(Path pluginDirectory,String filename)throws SQLException {
        if(filename==null||!filename.matches("[A-Za-z0-9._-]{1,96}")||filename.equals(".")||filename.equals(".."))throw new IllegalArgumentException("Invalid backup filename");
        try {
            Path root=Objects.requireNonNull(pluginDirectory).toAbsolutePath().normalize();Files.createDirectories(root);root=root.toRealPath();
            Path directory=root.resolve("backups");Files.createDirectories(directory);
            if(!directory.toRealPath().equals(directory))throw new IllegalArgumentException("Backup directory cannot redirect outside its configured location");
            Path target=directory.resolve(filename.endsWith(".db")?filename:filename+".db");
            if(!target.getParent().toRealPath().equals(directory))throw new IllegalArgumentException("Backup target escapes the backup directory");
            return backup(target);
        }catch(IOException failure){throw new SQLException("Cannot resolve backup directory",failure);}
    }
    private void rejectActiveDatabaseTarget(Path target)throws IOException {
        Path realDatabase=databasePath.toRealPath();
        for(Path active:List.of(databasePath,Path.of(databasePath+"-wal"),Path.of(databasePath+"-shm"),realDatabase,Path.of(realDatabase+"-wal"),Path.of(realDatabase+"-shm"))){
            Path canonical=active.getParent().toRealPath().resolve(active.getFileName());
            if(target.equals(canonical)||(Files.exists(target)&&Files.exists(active)&&Files.isSameFile(target,active)))throw new IllegalArgumentException("Backup target cannot replace the active database or its WAL/SHM files");
        }
    }
    private static int readUserVersion(Connection c)throws SQLException {try(Statement s=c.createStatement();ResultSet r=s.executeQuery("PRAGMA user_version")){if(!r.next())throw new SQLException("Missing SQLite user_version");return r.getInt(1);}}
    private static String sha256(Path file)throws IOException,SQLException {try{MessageDigest digest=MessageDigest.getInstance("SHA-256");try(InputStream input=Files.newInputStream(file)){byte[] buffer=new byte[8192];for(int read;(read=input.read(buffer))>=0;)if(read>0)digest.update(buffer,0,read);}return HexFormat.of().formatHex(digest.digest());}catch(NoSuchAlgorithmException impossible){throw new SQLException("SHA-256 unavailable",impossible);}}
    /** Keeps existing logical period IDs when administrators change the length of a period. */
    public record SimulationClock(long periodSeconds,long epochOrigin,long periodOrigin) {
        public long period(long epochSeconds){return Math.addExact(periodOrigin,Math.floorDiv(Math.subtractExact(epochSeconds,epochOrigin),periodSeconds));}
    }
    public synchronized SimulationClock simulationClock(long periodSeconds,long now)throws SQLException {
        if(periodSeconds<10||periodSeconds>86400||now<0)throw new IllegalArgumentException("Invalid simulation clock");
        return tx(s->{s.execute("CREATE TABLE IF NOT EXISTS simulation_clock(id INTEGER PRIMARY KEY CHECK(id=1),period_seconds INTEGER NOT NULL,epoch_origin INTEGER NOT NULL,period_origin INTEGER NOT NULL)");
            Optional<SimulationClock> saved=s.query("SELECT * FROM simulation_clock WHERE id=1",r->new SimulationClock(r.getLong("period_seconds"),r.getLong("epoch_origin"),r.getLong("period_origin"))).stream().findFirst();
            if(saved.isPresent()&&saved.get().periodSeconds()==periodSeconds)return saved.get();
            long previous=saved.map(clock->clock.period(now)).orElseGet(()->Math.floorDiv(now,periodSeconds));
            long last=s.query("SELECT COALESCE(MAX(last_period),-1) FROM city_state",r->r.getLong(1)).getFirst();
            SimulationClock clock=new SimulationClock(periodSeconds,now,Math.max(previous,last));
            s.execute("INSERT INTO simulation_clock(id,period_seconds,epoch_origin,period_origin) VALUES(1,?,?,?) ON CONFLICT(id) DO UPDATE SET period_seconds=excluded.period_seconds,epoch_origin=excluded.epoch_origin,period_origin=excluded.period_origin",periodSeconds,now,clock.periodOrigin());
            if(saved.isPresent())s.audit("migration","SIMULATION_PERIOD "+saved.get().periodSeconds()+" -> "+periodSeconds+" at="+clock.periodOrigin());return clock;
        });
    }
    @Override public synchronized void close() throws SQLException { connection.close(); }
}
