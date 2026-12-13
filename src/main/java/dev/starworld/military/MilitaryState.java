package dev.starworld.military;

import dev.starworld.domain.WorldState.Site;
import dev.starworld.integration.MilitarySupplyPort.*;
import dev.starworld.logistics.LogisticsState.AuthoritySnapshot;
import java.util.*;

public final class MilitaryState {
    private MilitaryState() {}
    public record Terms(UUID actor,UUID nation,UUID source,UUID depot,UUID route,String fingerprint,Kind kind,
                        UUID target,long targetCreated,Site destination,UUID line,UUID war,UUID battlefield,
                        Site start,Site end,UUID wall,int units,int interval,int maximumBatches,Map<String,Long> costs) {
        public Terms {
            Objects.requireNonNull(actor);Objects.requireNonNull(nation);Objects.requireNonNull(source);Objects.requireNonNull(depot);Objects.requireNonNull(route);Objects.requireNonNull(kind);
            Objects.requireNonNull(target);Objects.requireNonNull(destination);Objects.requireNonNull(line);Objects.requireNonNull(war);Objects.requireNonNull(battlefield);Objects.requireNonNull(start);Objects.requireNonNull(end);
            if(source.equals(depot)||fingerprint==null||!fingerprint.matches("[a-f0-9]{64}")||targetCreated<0||units<1||units>100||interval<1||interval>1000||maximumBatches<1||maximumBatches>100||(kind==Kind.SIEGE)!=(wall!=null))throw new IllegalArgumentException("Invalid frozen military terms");
            costs=MilitaryDefinitions.cost(costs);
        }
        public Request request(String id) {return new Request(id,actor,nation,source,depot,kind,target,targetCreated,destination,units,"StarWorld physical military supplies");}
        public long cargoUnits() {return costs.values().stream().mapToLong(Long::longValue).reduce(0,Math::addExact);}
        public Map<String,Long> maximumCost() {Map<String,Long> total=new TreeMap<>();costs.forEach((k,v)->total.put(k,Math.multiplyExact(v,maximumBatches)));return Map.copyOf(total);}
    }
    public record Plan(UUID id,Terms terms,String state,int emitted,long createdPeriod,long nextPeriod,String reason) {}
    public record Batch(String id,UUID planId,int sequence,Terms terms,String state,int progress,int travel,long lastPeriod,
                        int attempts,long nextAttempt,boolean cancelRequested,String reason,Receipt receipt) {
        public Request request() {return terms.request(id);}
        public boolean terminal() {return state.equals("DELIVERED")||state.equals("CANCELLED");}
    }
    public record Evidence(AuthoritySnapshot route,boolean founder,Optional<Target> target,Optional<Line> line,Optional<SiegeContext> siege,String error) {
        public Evidence {Objects.requireNonNull(route);Objects.requireNonNull(target);Objects.requireNonNull(line);Objects.requireNonNull(siege);Objects.requireNonNull(error);}
    }
    public record Work(List<Plan> plans,List<Batch> batches) {
        public Work {plans=List.copyOf(plans);batches=List.copyOf(batches);}
    }
    public record Dispatch(Batch batch,String lease) {}
    public record Result(Receipt receipt,String error) {public Result {Objects.requireNonNull(error);}}

    /** Frozen war identity and positions are checked against freshly detached Core observations. */
    public static Optional<String> limitation(Terms t,Evidence e,boolean capacity) {
        if(!e.error().isEmpty())return Optional.of(e.error());
        if(!e.founder())return Optional.of("原授权人不再是当前国家创始人");
        if(!t.nation().equals(e.route().cityNations().get(t.source()))||!t.nation().equals(e.route().cityNations().get(t.depot())))return Optional.of("补给城市归属变化");
        Target unit=e.target().orElse(null);
        if(unit==null||unit.kind()!=t.kind()||!unit.id().equals(t.target())||!unit.nation().equals(t.nation())||unit.createdAt()!=t.targetCreated()||!unit.position().equals(t.destination()))return Optional.of("军队身份、归属或补给位置变化");
        if(capacity&&t.units()>unit.capacity()-unit.stock())return Optional.of("目标补给余量不足以完整接收本批");
        Line line=e.line().orElse(null);
        if(line==null||!line.lineId().equals(t.line())||!line.warId().equals(t.war())||!line.battlefieldId().equals(t.battlefield())||!line.start().block().equals(t.start())||!line.end().block().equals(t.end()))return Optional.of("核心补给线或战场身份、端点变化");
        if(!line.combatAllowed())return Optional.of("战争已停战或结束");
        if(line.disrupted()||line.efficiency()<=0||line.capacity()<t.units()||!line.lineStatus().equals("ACTIVE"))return Optional.of("核心补给线中断或无有效运力");
        Set<UUID> side=line.attackers().contains(t.nation())?line.attackers():line.defenders().contains(t.nation())?line.defenders():Set.of();
        if(side.isEmpty()||line.controller()==null||!side.contains(line.controller()))return Optional.of("本国不在战场阵营或战场已失守");
        Point center=line.battlefieldCenter();Site p=t.destination();double dx=p.x()+0.5-center.x(),dz=p.z()+0.5-center.z();
        if(!p.worldId().equals(center.worldId())||!p.worldName().equals(center.worldName())||dx*dx+dz*dz>(double)line.battlefieldRadius()*line.battlefieldRadius())return Optional.of("补给目标不在绑定战场范围");
        if(t.kind()==Kind.SIEGE){SiegeContext siege=e.siege().orElse(null);Wall wall=siege==null?null:siege.wall().orElse(null);Set<UUID> opponent=line.attackers().contains(t.nation())?line.defenders():line.attackers();
            if(siege==null||!siege.unit().equals(unit)||!siege.deployed()||wall==null||!wall.id().equals(t.wall())||wall.health()<1||!opponent.contains(wall.nation())||!wall.position().worldId().equals(t.destination().worldId())||!wall.position().worldName().equals(t.destination().worldName()))return Optional.of("围城部署或敌方城墙目标变化");
        }
        return Optional.empty();
    }
}
