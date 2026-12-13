package dev.starworld.military;

import dev.starworld.domain.WorldState.*;
import dev.starworld.integration.*;
import dev.starworld.integration.MilitarySupplyPort.*;
import dev.starworld.logistics.*;
import dev.starworld.logistics.LogisticsState.*;
import dev.starworld.military.MilitaryState.*;
import dev.starworld.runtime.WorldRuntime;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

/** Bounded main-thread capture, serialized escrow, then explicit external receipt reconciliation. */
public final class MilitaryController {
    private static final UUID SYSTEM=new UUID(0,0);
    private final JavaPlugin plugin;
    private final WorldRuntime runtime;
    private final CoreBridge core;
    private final LogisticsController transport;
    private final LogisticsService logistics;
    private final MilitaryService service;
    private final MilitarySupplyPort port;
    private final AtomicBoolean ticking=new AtomicBoolean();
    public MilitaryController(JavaPlugin plugin,WorldRuntime runtime,CoreBridge core,LogisticsController transport,MilitaryService service,MilitarySupplyPort port) {
        this.plugin=plugin;this.runtime=runtime;this.core=core;this.transport=transport;this.logistics=transport.service();this.service=service;this.port=port;
    }
    private record Context(List<Route> routes,List<Node> nodes) {
        Context {routes=List.copyOf(routes);nodes=List.copyOf(nodes);}
    }
    private record Loaded(Work work,Context context) {}
    private record Captured(Map<UUID,Evidence> evidence,List<CoreCity> cities) {}
    public String status(){return port.status();}

    public CompletableFuture<Void> tickFuture() {
        if(!ticking.compareAndSet(false,true))return CompletableFuture.completedFuture(null);
        return runtime.async(()->{
            Work work=service.due(runtime.currentPeriod(),System.currentTimeMillis());Set<UUID> routes=new LinkedHashSet<>();
            work.plans().forEach(p->routes.add(p.terms().route()));work.batches().forEach(b->routes.add(b.terms().route()));return new Loaded(work,context(routes));
        }).thenCompose(loaded->runtime.globalFuture(()->capture(loaded))
                .thenCompose(captured->ensure(captured.cities()).thenCompose(v->runtime.async(()->service.advance(loaded.work(),captured.evidence(),System.currentTimeMillis()))))
                .thenCompose(dispatches->dispatches.isEmpty()?CompletableFuture.<Void>completedFuture(null):runtime.async(()->context(dispatches.stream().map(d->d.batch().terms().route()).collect(java.util.stream.Collectors.toSet()))).thenCompose(current->runtime.globalFuture(()->{
                    List<CompletableFuture<?>> jobs=new ArrayList<>();CorridorCapture budget=new CorridorCapture(plugin.getServer(),core);
                    for(Dispatch dispatch:dispatches){Result result=dispatch(dispatch,current,budget);jobs.add(runtime.async(()->service.finish(dispatch,result,System.currentTimeMillis())));}
                    return CompletableFuture.allOf(jobs.toArray(CompletableFuture[]::new));
                }).thenCompose(f->f))))
                .whenComplete((ignored,error)->ticking.set(false));
    }
    private Captured capture(Loaded loaded) {
        Map<UUID,Terms> terms=new LinkedHashMap<>();loaded.work().plans().forEach(p->terms.put(p.id(),p.terms()));loaded.work().batches().forEach(b->terms.put(b.planId(),b.terms()));
        var captured=transport.capture(SYSTEM,loaded.context().nodes(),loaded.context().routes(),cities(terms.values()),null);
        Map<UUID,Evidence> evidence=new HashMap<>();terms.forEach((id,t)->evidence.put(id,evidence(t,captured.authority())));
        return new Captured(Map.copyOf(evidence),captured.cities());
    }
    private Result dispatch(Dispatch dispatch,Context context,CorridorCapture budget) {
        Batch batch=dispatch.batch();Terms terms=batch.terms();
        try {
            Optional<Receipt> existing=port.receipt(terms.kind(),batch.id());if(existing.isPresent())return new Result(existing.get(),"");
            if(batch.cancelRequested())return new Result(port.cancel(batch.request()),"");
            List<Route> routes=context.routes().stream().filter(r->r.id().equals(terms.route())).toList();
            if(routes.size()!=1)throw new IllegalArgumentException("补给路线不存在");Set<UUID> nodeIds=new HashSet<>(routes.getFirst().nodes());List<Node> nodes=context.nodes().stream().filter(n->nodeIds.contains(n.id())).toList();
            if(!routes.getFirst().enabled()||nodes.size()!=nodeIds.size()||nodes.stream().anyMatch(n->!n.enabled()||!n.nationId().equals(terms.nation())))throw new IllegalArgumentException("补给路线或节点已停用、归属变化");
            var captured=transport.capture(SYSTEM,nodes,routes,Set.of(terms.source(),terms.depot()),null,budget);
            Evidence current=evidence(terms,captured.authority());MilitaryState.limitation(terms,current,true).ifPresent(reason->{throw new IllegalArgumentException(reason);});
            Corridor.Proof proof=current.route().corridors().get(terms.route());
            if(proof==null||!proof.pass()||!proof.fingerprint().equals(terms.fingerprint()))throw new IllegalArgumentException("最终交付前道路或领土已失效");
            return new Result(port.deliver(batch.request()),"");
        } catch(RuntimeException failure){return new Result(null,message(failure));}
    }
    private Evidence evidence(Terms terms,AuthoritySnapshot authority) {
        boolean founder=founder(terms.actor(),terms.nation());
        try {Optional<SiegeContext> siege=terms.kind()==Kind.SIEGE?port.siegeContext(terms.target()):Optional.empty();
            Optional<Target> target=terms.kind()==Kind.SIEGE?siege.map(SiegeContext::unit):port.target(terms.kind(),terms.target());
            return new Evidence(authority,founder,target,port.line(terms.line()),siege,"");
        } catch(RuntimeException failure){return new Evidence(authority,founder,Optional.empty(),Optional.empty(),Optional.empty(),message(failure));}
    }
    private boolean founder(UUID actor,UUID nation) {return core.playerCity(actor).filter(city->city.nationId().equals(nation)&&core.canGovern(actor,city.cityId())).isPresent();}
    private Context context(Collection<UUID> ids)throws Exception {
        Map<UUID,Route> routes=new LinkedHashMap<>();Map<UUID,Node> nodes=new LinkedHashMap<>();
        for(UUID id:ids){Optional<Route> found=logistics.route(id);if(found.isEmpty())continue;Route route=found.get();routes.put(id,route);for(UUID nodeId:route.nodes())logistics.node(nodeId).ifPresent(node->nodes.put(nodeId,node));}
        return new Context(new ArrayList<>(routes.values()),new ArrayList<>(nodes.values()));
    }
    private static Set<UUID> cities(Collection<Terms> terms) {Set<UUID> ids=new HashSet<>();terms.forEach(t->{ids.add(t.source());ids.add(t.depot());});return Set.copyOf(ids);}
    public boolean execute(Player player,String[] args) {
        if(args.length==0||!args[0].equalsIgnoreCase("supply"))return false;
        try {
            String op=args.length<2?"help":args[1].toLowerCase(Locale.ROOT);
            switch(op){
                case "draft"->draft(player,args);
                case "confirm","cancel"->{
                    require(args.length==3,"/sw supply "+op+" <计划UUID>");UUID id=UUID.fromString(args[2]);
                    runtime.reply(player,runtime.async(()->{Plan p=service.plan(id).orElseThrow(()->new IllegalArgumentException("未知补给计划"));return new Loaded(new Work(List.of(p),List.of()),context(Set.of(p.terms().route())));}),loaded->{
                        Plan plan=loaded.work().plans().getFirst();require(founder(player.getUniqueId(),plan.terms().nation())&&plan.terms().actor().equals(player.getUniqueId()),"需要原授权国家创始人");Captured captured=capture(loaded);Evidence e=captured.evidence().get(id);
                        runtime.reply(player,ensure(captured.cities()).thenCompose(v->runtime.async(()->op.equals("confirm")?service.confirm(id,player.getUniqueId(),e):service.cancel(id,player.getUniqueId(),e))),p->show(player,p));
                    });
                }
                case "list"->{require(args.length<=3,"/sw supply list [页码]");CoreCity city=current(player);int page=args.length==3?Integer.parseInt(args[2]):1;require(page>=1&&page<=1001,"页码须为1至1001");runtime.reply(player,runtime.async(()->service.plans(city.cityId(),(page-1)*10)),plans->{if(plans.isEmpty())player.sendMessage("§7暂无本城补给计划");for(Plan p:plans)show(player,p);});}
                case "show"->{require(args.length==3,"/sw supply show <计划UUID>");UUID id=UUID.fromString(args[2]);CoreCity city=current(player);runtime.reply(player,runtime.async(()->service.plan(id).orElseThrow()),p->{require(p.terms().nation().equals(city.nationId()),"只能查看本国军需");show(player,p);runtime.reply(player,runtime.async(()->service.batches(id)),batches->batches.stream().limit(10).forEach(b->player.sendMessage("§7批次 "+b.sequence()+" · "+b.state()+" · "+b.progress()+"/"+b.travel()+" · "+b.reason())));});}
                case "target"->{require(args.length==4,"/sw supply target <army|siege> <目标UUID>");Kind kind=Kind.valueOf(args[2].toUpperCase(Locale.ROOT));Target target=port.target(kind,UUID.fromString(args[3])).orElseThrow(()->new IllegalArgumentException("目标未加载"));require(target.nation().equals(current(player).nationId()),"只能查看本国目标");player.sendMessage("§e目标 "+target.id()+" · "+target.state()+" · 补给 "+target.stock()+"/"+target.capacity()+" · "+target.position());}
                default->{player.sendMessage("§e/sw supply draft <路线UUID> <army|siege> <目标UUID> <每批补给点> <最多批数> <间隔周期> <核心补给线UUID>");player.sendMessage("§e/sw supply confirm|cancel|show <计划UUID> · list [页码] · target <army|siege> <目标UUID>");player.sendMessage("§7本国双城路线须先绑定实体通道；源点和终点须与核心补给线重合，围城器械须已部署并绑定敌方城墙。预览显示最大实物预算，确认后逐批运输。");}
            }
        } catch(IllegalArgumentException failure){player.sendMessage("§c"+failure.getMessage());}
        return true;
    }
    private void draft(Player player,String[] args) {
        require(args.length==9,"/sw supply draft <路线UUID> <army|siege> <目标UUID> <每批点数> <批数> <间隔> <核心补给线UUID>");
        UUID routeId=UUID.fromString(args[2]),targetId=UUID.fromString(args[4]),lineId=UUID.fromString(args[8]),id=UUID.randomUUID();Kind kind=Kind.valueOf(args[3].toUpperCase(Locale.ROOT));
        int units=Integer.parseInt(args[5]),batches=Integer.parseInt(args[6]),interval=Integer.parseInt(args[7]);CoreCity city=current(player);UUID actor=player.getUniqueId();require(founder(actor,city.nationId()),"补给预算需要当前国家创始人");
        runtime.reply(player,runtime.async(()->context(Set.of(routeId))),context->{
            CoreCity fresh=current(player);require(fresh.cityId().equals(city.cityId())&&fresh.nationId().equals(city.nationId())&&founder(actor,city.nationId()),"城市或创始人权限已变化");
            require(context.routes().size()==1,"未知补给路线");Route route=context.routes().getFirst();require(route.originCity().equals(city.cityId()),"请从本城发起补给");
            var captured=transport.capture(actor,context.nodes(),context.routes(),Set.of(),player);Corridor.Proof proof=captured.authority().corridors().get(route.id());require(proof!=null&&proof.pass(),"请先为路线绑定完整实体通道");
            Optional<SiegeContext> siege=kind==Kind.SIEGE?port.siegeContext(targetId):Optional.empty();Target target=(kind==Kind.SIEGE?siege.map(SiegeContext::unit):port.target(kind,targetId)).orElseThrow(()->new IllegalArgumentException("军需目标不可用"));
            Line line=port.line(lineId).orElseThrow(()->new IllegalArgumentException("核心战场补给线不可用"));UUID wall=kind==Kind.SIEGE?siege.orElseThrow().wall().orElseThrow(()->new IllegalArgumentException("围城器械尚未绑定城墙目标")).id():null;
            Terms terms=new Terms(actor,city.nationId(),route.originCity(),route.targetCity(),route.id(),proof.fingerprint(),kind,target.id(),target.createdAt(),target.position(),line.lineId(),line.warId(),line.battlefieldId(),line.start().block(),line.end().block(),wall,units,interval,batches,service.definitions().cost(kind,units));
            Evidence e=new Evidence(captured.authority(),true,Optional.of(target),Optional.of(line),siege,"");
            runtime.reply(player,ensure(captured.cities()).thenCompose(v->runtime.async(()->service.draft(id,terms,e))),p->{show(player,p);player.sendMessage("§e确认最大物资预算后执行 /sw supply confirm "+p.id()+"；道路维护另按实际运输周期收取。");});
        });
    }
    private CompletableFuture<Void> ensure(List<CoreCity> cities) {return CompletableFuture.allOf(cities.stream().map(runtime::open).toArray(CompletableFuture[]::new));}
    private CoreCity current(Player player){return runtime.playerCity(player).orElseThrow(()->new IllegalArgumentException("请先加入StarCore城市"));}
    private static void show(Player p,Plan plan) {p.sendMessage("§e补给计划 "+plan.id()+" · "+plan.state()+" · 已发 "+plan.emitted()+"/"+plan.terms().maximumBatches()+"批 · "+plan.reason());p.sendMessage("§7每批 "+plan.terms().units()+" 点 / "+plan.terms().costs()+"；最短间隔 "+plan.terms().interval()+" 周期；最大实物预算 "+plan.terms().maximumCost());}
    private static void require(boolean condition,String message){if(!condition)throw new IllegalArgumentException(message);}
    private static String message(Throwable failure){while(failure.getCause()!=null)failure=failure.getCause();return failure.getMessage()==null?failure.getClass().getSimpleName():failure.getMessage();}
}
