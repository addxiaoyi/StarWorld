package dev.starworld.military;

import dev.starworld.integration.MilitarySupplyPort.*;
import dev.starworld.logistics.LogisticsService;
import dev.starworld.logistics.LogisticsState.Route;
import dev.starworld.military.MilitaryState.*;
import dev.starworld.persistence.WorldStore;
import java.sql.*;
import java.util.*;

/** Serialized local escrow and dispatch journal. No Bukkit or Core mutations occur here. */
public final class MilitaryService {
    private static final long LEASE_MILLIS=30_000;
    private final WorldStore store;
    private final LogisticsService logistics;
    private final MilitaryDefinitions definitions;
    private final String namespace;
    public MilitaryService(WorldStore store,LogisticsService logistics,MilitaryDefinitions definitions)throws SQLException {
        this.store=Objects.requireNonNull(store);this.logistics=Objects.requireNonNull(logistics);this.definitions=Objects.requireNonNull(definitions);
        namespace=store.tx(s->{
            s.execute("CREATE TABLE IF NOT EXISTS military_meta(key TEXT PRIMARY KEY,value TEXT NOT NULL)");
            s.execute("INSERT OR IGNORE INTO military_meta VALUES('schema','1')");
            if(!s.query("SELECT value FROM military_meta WHERE key='schema'",r->r.getString(1)).equals(List.of("1")))throw new IllegalStateException("Unsupported military schema");
            s.execute("INSERT OR IGNORE INTO military_meta VALUES('namespace',?)",UUID.randomUUID());
            s.execute("INSERT OR IGNORE INTO military_meta VALUES('period','0')");
            s.execute("CREATE TABLE IF NOT EXISTS military_plan(id TEXT PRIMARY KEY,source TEXT NOT NULL REFERENCES city_state(id),nation TEXT NOT NULL,terms TEXT NOT NULL,state TEXT NOT NULL,emitted INTEGER NOT NULL DEFAULT 0,created_period INTEGER NOT NULL,next_period INTEGER NOT NULL,reason TEXT NOT NULL DEFAULT '')");
            s.execute("CREATE INDEX IF NOT EXISTS military_plan_due ON military_plan(state,next_period,created_period,id)");
            s.execute("CREATE INDEX IF NOT EXISTS military_plan_city ON military_plan(source,created_period,id)");
            s.execute("CREATE TABLE IF NOT EXISTS military_batch(id TEXT PRIMARY KEY,plan TEXT NOT NULL REFERENCES military_plan(id),sequence INTEGER NOT NULL,terms TEXT NOT NULL,state TEXT NOT NULL,progress INTEGER NOT NULL DEFAULT 0,travel INTEGER NOT NULL,last_period INTEGER NOT NULL,attempts INTEGER NOT NULL DEFAULT 0,next_attempt INTEGER NOT NULL DEFAULT 0,lease TEXT,cancel_requested INTEGER NOT NULL DEFAULT 0,reason TEXT NOT NULL DEFAULT '',outcome TEXT,before_stock INTEGER,after_stock INTEGER,committed INTEGER,UNIQUE(plan,sequence))");
            s.execute("CREATE INDEX IF NOT EXISTS military_batch_due ON military_batch(state,last_period,next_attempt,id)");
            return s.query("SELECT value FROM military_meta WHERE key='namespace'",r->r.getString(1)).getFirst();
        });
    }
    public MilitaryDefinitions definitions(){return definitions;}
    public Plan draft(UUID id,Terms terms,Evidence evidence)throws SQLException {
        return store.tx(s->{
            fresh(evidence.route().period());requireActor(terms,terms.actor(),evidence);requireTerms(terms,evidence,false);
            if(terms.units()>definitions.maximumUnits()||terms.maximumBatches()>definitions.maximumBatches()||terms.interval()<definitions.minimumInterval()||terms.interval()>definitions.maximumInterval()
                    ||!terms.costs().equals(definitions.cost(terms.kind(),terms.units())))throw new IllegalArgumentException("补给预算与当前配置不符");
            Optional<Plan> previous=plan(id);if(previous.isPresent()){if(!previous.get().terms().equals(terms))throw new IllegalArgumentException("补给计划ID冲突");return previous.get();}
            s.execute("UPDATE military_plan SET state='EXPIRED',reason='预算确认已过期' WHERE source=? AND state='DRAFT' AND created_period+24<=?",terms.source(),evidence.route().period());
            if(s.query("SELECT COUNT(*) FROM military_plan WHERE source=? AND state NOT IN ('COMPLETED','CANCELLED','EXPIRED')",r->r.getLong(1),terms.source()).getFirst()>=definitions.plansPerCity())throw new IllegalArgumentException("城市补给计划已达上限");
            s.execute("INSERT INTO military_plan(id,source,nation,terms,state,created_period,next_period) VALUES(?,?,?,?,'DRAFT',?,?)",id,terms.source(),terms.nation(),MilitaryCodec.encode(terms),evidence.route().period(),evidence.route().period());
            s.audit(terms.actor().toString(),"MILITARY DRAFT "+id+" maximum="+terms.maximumCost());return plan(id).orElseThrow();
        });
    }
    public Plan confirm(UUID id,UUID actor,Evidence evidence)throws SQLException {
        return store.tx(s->{fresh(evidence.route().period());Plan plan=plan(id).orElseThrow();requireActor(plan.terms(),actor,evidence);requireTerms(plan.terms(),evidence,false);
            if(!plan.state().equals("DRAFT")){if(Set.of("ACTIVE","PAUSED","DRAINING").contains(plan.state()))return plan;throw new IllegalArgumentException("计划不可确认");}
            if(evidence.route().period()>=Math.addExact(plan.createdPeriod(),24))throw new IllegalArgumentException("预算已过期，请重新预览");
            s.execute("UPDATE military_plan SET state='ACTIVE',next_period=?,reason='' WHERE id=?",evidence.route().period(),id);s.audit(actor.toString(),"MILITARY CONFIRM "+id+" maximum="+plan.terms().maximumCost());return plan(id).orElseThrow();});
    }
    /** Stops future batches. Any prior external attempt still requires a terminal Core receipt. */
    public Plan cancel(UUID id,UUID actor,Evidence evidence)throws SQLException {
        return store.tx(s->{fresh(evidence.route().period());Plan p=plan(id).orElseThrow();requireActor(p.terms(),actor,evidence);
            if(Set.of("CANCELLED","COMPLETED","EXPIRED").contains(p.state()))return p;
            s.execute("UPDATE military_plan SET state='CANCELLING',reason='已停止新批次，等待在途回执与原物返还' WHERE id=?",id);
            s.execute("UPDATE military_batch SET cancel_requested=1,next_attempt=0 WHERE plan=? AND state NOT IN ('DELIVERED','CANCELLED')",id);
            finishPlan(id,evidence.route().period());s.audit(actor.toString(),"MILITARY CANCEL REQUEST "+id);return plan(id).orElseThrow();});
    }
    public Optional<Plan> plan(UUID id)throws SQLException {return store.query("SELECT * FROM military_plan WHERE id=?",this::readPlan,id).stream().findFirst();}
    public Optional<Batch> batch(String id)throws SQLException {return store.query("SELECT * FROM military_batch WHERE id=?",this::readBatch,id).stream().findFirst();}
    public List<Plan> plans(UUID city,int offset)throws SQLException {if(offset<0||offset>10000)throw new IllegalArgumentException("计划页码超限");return store.query("SELECT * FROM military_plan WHERE source=? ORDER BY created_period DESC,id LIMIT 10 OFFSET ?",this::readPlan,city,offset);}
    public List<Batch> batches(UUID plan)throws SQLException {return store.query("SELECT * FROM military_batch WHERE plan=? ORDER BY sequence DESC LIMIT 100",this::readBatch,plan);}
    public Work due(long period,long now)throws SQLException {
        if(period<0||now<0)throw new IllegalArgumentException("Invalid military clock");
        List<Plan> plans=store.query("SELECT * FROM military_plan WHERE state IN ('ACTIVE','PAUSED') AND next_period<=? ORDER BY next_period,created_period,id LIMIT ?",this::readPlan,period,definitions.batchSize());
        List<Batch> batches=store.query("SELECT * FROM military_batch WHERE state NOT IN ('DELIVERED','CANCELLED','REVIEW') AND ((state IN ('TRANSIT','RETURN_PENDING') AND last_period<?) OR (state IN ('READY','RETRY','IN_FLIGHT') AND next_attempt<=?) OR (cancel_requested=1 AND state='TRANSIT')) ORDER BY last_period,next_attempt,id LIMIT ?",this::readBatch,period,now,definitions.batchSize());
        return new Work(plans,batches);
    }
    /** A skipped offline interval creates at most one new batch and one journey step. */
    public List<Dispatch> advance(Work work,Map<UUID,Evidence> evidence,long now)throws SQLException {
        if(work.plans().size()>definitions.batchSize()||work.batches().size()>definitions.batchSize()||now<0)throw new IllegalArgumentException("Military batch limit");
        return store.tx(s->{
            List<Dispatch> dispatches=new ArrayList<>();
            for(Batch captured:work.batches()){
                Batch b=batch(captured.id()).orElseThrow();Evidence e=evidence.get(b.planId());if(e==null||b.terminal()||b.state().equals("REVIEW"))continue;
                long period=e.route().period();fresh(period);
                if(b.state().equals("RETURN_PENDING")){tryReturn(b,e);continue;}
                if(b.state().equals("IN_FLIGHT")&&b.nextAttempt()>now)continue;
                if(b.cancelRequested()||b.attempts()>0){
                    // History remains queryable even after war/authority changes. The main thread
                    // revalidates all authority before making any NEW delivery or cancellation.
                    if(b.nextAttempt()<=now)dispatches.add(lease(b,now));continue;
                }
                String problem=problem(b.terms(),e,b.state().equals("TRANSIT"));
                if(problem!=null){note(b,period,problem);if(!b.state().equals("TRANSIT"))s.execute("UPDATE military_batch SET next_attempt=? WHERE id=?",Math.addExact(now,5000),b.id());continue;}
                if(b.state().equals("TRANSIT")){
                    if(b.lastPeriod()>=period)continue;
                    Optional<String> blocked=logistics.reserveMilitaryJourney(b.terms().route(),b.terms().nation(),b.terms().cargoUnits(),e.route());
                    if(blocked.isPresent()){note(b,period,blocked.get());continue;}
                    int progress=Math.min(b.travel(),b.progress()+1);s.execute("UPDATE military_batch SET progress=?,last_period=?,state=?,reason='' WHERE id=?",progress,period,progress==b.travel()?"READY":"TRANSIT",b.id());
                    b=batch(b.id()).orElseThrow();
                }
                if(Set.of("READY","RETRY","IN_FLIGHT").contains(b.state())&&b.nextAttempt()<=now)dispatches.add(lease(b,now));
            }
            for(Plan captured:work.plans()){
                Plan p=plan(captured.id()).orElseThrow();Evidence e=evidence.get(p.id());if(e==null||!Set.of("ACTIVE","PAUSED").contains(p.state())||p.nextPeriod()>e.route().period())continue;
                long period=e.route().period();fresh(period);
                if(openBatches(p.id())>0){pause(p,period,"上一批尚未结束");continue;}
                if(p.emitted()>=p.terms().maximumBatches()){finishPlan(p.id(),period);continue;}
                String problem=problem(p.terms(),e,true);if(problem!=null){pause(p,period,problem);continue;}
                Map<String,Long> stock=s.stock(p.terms().source());
                if(p.terms().costs().entrySet().stream().anyMatch(v->stock.getOrDefault(v.getKey(),0L)<v.getValue())){pause(p,period,"源城实物军需不足");continue;}
                int sequence=p.emitted()+1;String id="starworld:military:"+namespace+":"+p.id()+":"+sequence;
                int travel=logistics.route(p.terms().route()).orElseThrow().travelPeriods();
                for(var cost:p.terms().costs().entrySet())s.stock(p.terms().source(),cost.getKey(),stock.getOrDefault(cost.getKey(),0L)-cost.getValue());
                s.execute("INSERT INTO military_batch(id,plan,sequence,terms,state,travel,last_period) VALUES(?,?,?,?,'TRANSIT',?,?)",id,p.id(),sequence,MilitaryCodec.encode(p.terms()),travel,period);
                s.execute("UPDATE military_plan SET emitted=?,state=?,next_period=?,reason='' WHERE id=?",sequence,sequence>=p.terms().maximumBatches()?"DRAINING":"ACTIVE",Math.addExact(period,p.terms().interval()),p.id());
                s.audit("military","MILITARY ESCROW "+id+" "+p.terms().costs());
            }
            return List.copyOf(dispatches);
        });
    }
    /** Late acknowledgements cannot alter a newer lease; mismatched receipts never release goods. */
    public boolean finish(Dispatch dispatch,Result result,long now)throws SQLException {
        return store.tx(s->{Batch b=batch(dispatch.batch().id()).orElseThrow();String lease=s.query("SELECT COALESCE(lease,'') FROM military_batch WHERE id=?",r->r.getString(1),b.id()).getFirst();
            if(!b.state().equals("IN_FLIGHT")||!lease.equals(dispatch.lease()))return false;
            if(result.receipt()==null){long delay=Math.min(300_000,1000L*(1L<<Math.min(b.attempts(),8)));s.execute("UPDATE military_batch SET state='RETRY',lease=NULL,next_attempt=?,reason=? WHERE id=?",Math.addExact(now,delay),bounded(result.error()),b.id());return true;}
            Receipt receipt=result.receipt();
            if(!receipt.request().equals(b.request())){s.execute("UPDATE military_batch SET state='REVIEW',lease=NULL,reason='核心回执与冻结请求不符，保留托管' WHERE id=?",b.id());return true;}
            String state=receipt.outcome()==Outcome.DELIVERED?"DELIVERED":"RETURN_PENDING";
            s.execute("UPDATE military_batch SET state=?,lease=NULL,next_attempt=0,outcome=?,before_stock=?,after_stock=?,committed=?,reason=? WHERE id=?",state,receipt.outcome().name(),receipt.before(),receipt.after(),receipt.committedAt(),state.equals("DELIVERED")?"实物军需已交付":"核心已取消，等待原仓返还",b.id());
            if(receipt.outcome()==Outcome.CANCELLED)s.execute("UPDATE military_plan SET state='CANCELLING' WHERE id=?",b.planId());
            finishPlan(b.planId(),b.lastPeriod());s.audit("military","MILITARY "+state+" "+b.id());return true;
        });
    }
    private Dispatch lease(Batch b,long now)throws SQLException {
        String lease=UUID.randomUUID().toString();store.execute("UPDATE military_batch SET state='IN_FLIGHT',attempts=attempts+1,next_attempt=?,lease=?,reason='' WHERE id=?",Math.addExact(now,LEASE_MILLIS),lease,b.id());return new Dispatch(batch(b.id()).orElseThrow(),lease);
    }
    private void tryReturn(Batch b,Evidence e)throws SQLException {
        if(b.receipt()==null||b.receipt().outcome()!=Outcome.CANCELLED)throw new IllegalStateException("Cancellation receipt missing");
        long period=e.route().period();UUID source=b.terms().source(),nation=b.terms().nation();
        if(!nation.equals(e.route().cityNations().get(source))||store.view(source).map(v->!v.nationId().equals(nation)).orElse(true)){note(b,period,"原城归属变化，已取消物资继续托管");return;}
        Map<String,Long> stock=store.stock(source);long capacity=store.cityCapacity(source);
        if(b.terms().costs().entrySet().stream().anyMatch(v->v.getValue()>capacity-stock.getOrDefault(v.getKey(),0L))){note(b,period,"原仓已满，取消物资继续托管");return;}
        for(var cost:b.terms().costs().entrySet())store.stock(source,cost.getKey(),Math.addExact(stock.getOrDefault(cost.getKey(),0L),cost.getValue()));
        store.execute("UPDATE military_batch SET state='CANCELLED',last_period=?,reason='终止回执已核对，原物已返还' WHERE id=?",period,b.id());finishPlan(b.planId(),period);store.audit("military","MILITARY RETURN "+b.id());
    }
    private void finishPlan(UUID id,long period)throws SQLException {
        Plan p=plan(id).orElseThrow();if(openBatches(id)>0)return;
        if(p.state().equals("CANCELLING"))store.execute("UPDATE military_plan SET state='CANCELLED',reason='新批次已停止，在途结果均已确认' WHERE id=?",id);
        else if(p.emitted()>=p.terms().maximumBatches())store.execute("UPDATE military_plan SET state='COMPLETED',reason='全部限定批次完成' WHERE id=?",id);
    }
    private long openBatches(UUID id)throws SQLException {return store.query("SELECT COUNT(*) FROM military_batch WHERE plan=? AND state NOT IN ('DELIVERED','CANCELLED')",r->r.getLong(1),id).getFirst();}
    private void note(Batch b,long period,String reason)throws SQLException {store.execute("UPDATE military_batch SET last_period=?,reason=? WHERE id=?",period,bounded(reason),b.id());}
    private void pause(Plan p,long period,String reason)throws SQLException {store.execute("UPDATE military_plan SET state='PAUSED',next_period=?,reason=? WHERE id=?",Math.addExact(period,1),bounded(reason),p.id());}
    private String problem(Terms t,Evidence e,boolean capacity)throws SQLException {try{requireTerms(t,e,capacity);return null;}catch(IllegalArgumentException blocked){return blocked.getMessage();}}
    private void requireTerms(Terms t,Evidence e,boolean capacity)throws SQLException {
        MilitaryState.limitation(t,e,capacity).ifPresent(reason->{throw new IllegalArgumentException(reason);});
        Route route=logistics.requireMilitaryRoute(t.route(),t.nation(),e.route());
        if(!route.originCity().equals(t.source())||!route.targetCity().equals(t.depot())||!e.route().corridors().get(route.id()).fingerprint().equals(t.fingerprint())||t.cargoUnits()>route.capacity())throw new IllegalArgumentException("冻结补给路线或容量不符");
        var first=logistics.node(route.nodes().getFirst()).orElseThrow().site();var last=logistics.node(route.nodes().getLast()).orElseThrow().site();
        if(!atop(first).equals(t.start())||!atop(last).equals(t.end())||!t.end().equals(t.destination()))throw new IllegalArgumentException("核心补给线端点必须对应道路起点与补给驻地");
    }
    public static dev.starworld.domain.WorldState.Site atop(dev.starworld.domain.WorldState.Site site) {return new dev.starworld.domain.WorldState.Site(site.worldId(),site.worldName(),site.x(),Math.addExact(site.y(),1),site.z());}
    private static void requireActor(Terms t,UUID actor,Evidence e) {if(!t.actor().equals(actor)||!e.founder())throw new IllegalArgumentException("需要原授权国家创始人确认");}
    private void fresh(long period)throws SQLException {long latest=store.query("SELECT value FROM military_meta WHERE key='period'",r->Long.parseLong(r.getString(1))).getFirst();if(period<latest)throw new IllegalArgumentException("军需证据周期过期");store.execute("UPDATE military_meta SET value=? WHERE key='period'",period);}
    private static String bounded(String message) {return message.substring(0,Math.min(300,message.length()));}
    private Plan readPlan(ResultSet r)throws SQLException {return new Plan(UUID.fromString(r.getString("id")),MilitaryCodec.decode(r.getString("terms")),r.getString("state"),r.getInt("emitted"),r.getLong("created_period"),r.getLong("next_period"),r.getString("reason"));}
    private Batch readBatch(ResultSet r)throws SQLException {String id=r.getString("id");Terms terms=MilitaryCodec.decode(r.getString("terms"));String outcome=r.getString("outcome");Receipt receipt=outcome==null?null:new Receipt(terms.request(id),Outcome.valueOf(outcome),r.getInt("before_stock"),r.getInt("after_stock"),r.getLong("committed"));return new Batch(id,UUID.fromString(r.getString("plan")),r.getInt("sequence"),terms,r.getString("state"),r.getInt("progress"),r.getInt("travel"),r.getLong("last_period"),r.getInt("attempts"),r.getLong("next_attempt"),r.getInt("cancel_requested")==1,r.getString("reason"),receipt);}
}
