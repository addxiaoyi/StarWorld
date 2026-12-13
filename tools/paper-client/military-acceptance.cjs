#!/usr/bin/env node
'use strict';

// Real clients, public Core services and public StarWorld commands only.
const fs=require('node:fs'),path=require('node:path'),assert=require('node:assert/strict');
const {createRequire}=require('node:module');
const {Paper,connect,botMessage:sendCommand,properties,configuredNumber,hash,requireFile,waitUntil,argumentsOf}=require('./acceptance.cjs');
const lastCommand=new WeakMap(),read=file=>JSON.parse(fs.readFileSync(file,'utf8'));
async function command(bot,...args){const delay=1100-(Date.now()-(lastCommand.get(bot)||0));if(delay>0)await new Promise(resolve=>setTimeout(resolve,delay));lastCommand.set(bot,Date.now());return sendCommand(bot,...args);}
async function fixture(server,action,bot,suffix=''){
  const from=server.lines.length,marker=action.startsWith('mil-')?'SW_FIXTURE_MILITARY ':'SW_FIXTURE_EXPANSION ';
  const observedAction=['mil-disrupt','mil-repair','mil-lose','mil-retake','mil-move','mil-return','mil-deplete','mil-attack'].includes(action)?'mil-snapshot':action;
  server.command('swfixture '+action+' '+bot.username+(suffix?' '+suffix:''));
  return waitUntil(()=>{server.check();if(bot.failure)throw bot.failure;for(const line of server.lines.slice(from)){
    assert(!line.includes('SW_FIXTURE_FAILED'),line);const at=line.indexOf(marker);if(at<0)continue;
    const value=JSON.parse(line.slice(at+marker.length));if(value.action===observedAction&&value.player===bot.username)return value.observed;
  }return null;},20000,action);
}
const stock=(s,item,city='source')=>s[city].stock['minecraft:'+item]||0;
const plan=(s,id)=>s.plans.find(p=>p.id===id),batches=(s,id)=>s.batches.filter(b=>b.planId===id).sort((a,b)=>a.sequence-b.sequence);
async function main(){
  const args=argumentsOf(process.argv.slice(2));if(args.help){console.log('node military-acceptance.cjs --java <java21> --paper <paper.jar> --runtime <prepared-isolated-military-runtime> --client-deps <mineflayer>');return;}
  for(const name of ['java','paper','runtime'])assert(args[name],'Missing --'+name);
  const options={java:requireFile(args.java),paper:requireFile(args.paper),runtime:path.resolve(args.runtime),jvmArgs:['-Xms128m','-Xmx512m','-XX:ActiveProcessorCount=2','-XX:+UseSerialGC']};
  const runtime=options.runtime,plugins=path.join(runtime,'plugins'),config=path.join(plugins,'StarWorld');
  assert.equal(fs.readFileSync(path.join(runtime,'.starworld-smoke-runtime'),'utf8').trim(),'StarWorld isolated Paper smoke runtime v1');
  const props=properties(path.join(runtime,'server.properties'));assert.equal(props['server-ip'],'127.0.0.1');assert.equal(props['online-mode'],'false');assert.equal(properties(path.join(runtime,'eula.txt')).eula,'true');options.port=Number(props['server-port']);
  assert.equal(configuredNumber(path.join(config,'config.yml'),'period-seconds'),10);assert.equal(configuredNumber(path.join(config,'config.yml'),'event-chance'),0);assert.equal(configuredNumber(path.join(config,'logistics.yml'),'blocks-per-period'),8);
  assert.match(fs.readFileSync(path.join(plugins,'StarCore/config.yml'),'utf8'),/^\s+auto-supply-in-territory: false\s*$/m);
  const unit=read(path.join(__dirname,'../../docs/evidence/unit-tests.json')),upstream=read(path.join(runtime,'STARCORE-PROVENANCE.json')),prep=read(path.join(runtime,'PREPARATION.json'));
  assert.match(unit.version,/^1\.(?:1[1-9]|[2-9][0-9]+)\./);assert.equal(unit.artifact_sha256,hash(path.join(plugins,'StarWorld.jar')));assert(unit.totals.tests>0);assert.equal(unit.totals.failures+unit.totals.errors+unit.totals.skipped,0);
  assert.equal(upstream.artifact_sha256,hash(path.join(plugins,'StarCore.jar')));assert.equal(prep.targetPluginSha256,unit.artifact_sha256);assert.equal(prep.suite,'military');assert.equal(prep.runnerSha256,hash(__filename));assert.equal(prep.fixtureSha256,hash(path.join(plugins,'StarWorldFixture.jar')));assert.equal(prep.acceptanceHelperSha256,hash(path.join(__dirname,'acceptance.cjs')));
  const requireClient=args['client-deps']?createRequire(path.resolve(args['client-deps'],'package.json')):require,mineflayer=requireClient('mineflayer');
  const directory=path.join(runtime,'military-acceptance',new Date().toISOString().replace(/[:.]/g,'-'));fs.mkdirSync(directory,{recursive:true});
  const evidence={schema:1,suite:'real-paper-physical-military-supplies',status:'running',version:unit.version,artifactSha256:unit.artifact_sha256,startedAt:new Date().toISOString(),minecraft:'1.21.11',node:process.version,mineflayer:requireClient('mineflayer/package.json').version,
    paperSha256:hash(options.paper),runnerSha256:hash(__filename),acceptanceHelperSha256:hash(path.join(__dirname,'acceptance.cjs')),upstream,preparationSha256:hash(path.join(runtime,'PREPARATION.json')),pluginJars:{},configSha256:{},steps:[],
    testTuning:{jvmArgs:options.jvmArgs,nodeExecArgv:process.execArgv,periodSeconds:10,blocksPerPeriod:8,eventChance:0,physicalSeedsAreProductionEvidence:false,treasurySeedIsEarnedIncome:false,explicitPublicUnitSeed:true,armyAutomaticTreasurySupplyDisabled:true,upstreamSupplyLineStockIsReadOnly:true}};
  for(const file of fs.readdirSync(plugins))if(file.endsWith('.jar'))evidence.pluginJars[file]=hash(path.join(plugins,file));
  for(const file of fs.readdirSync(config))if(file.endsWith('.yml'))evidence.configSha256[file]=hash(path.join(config,file));evidence.configSha256['StarCore/config.yml']=hash(path.join(plugins,'StarCore/config.yml'));
  const save=()=>fs.writeFileSync(path.join(directory,'evidence.json'),JSON.stringify(evidence,null,2)+'\n');
  const stage=async(name,work)=>{const step={name,status:'running',startedAt:new Date().toISOString()};evidence.steps.push(step);save();try{step.observed=await work();step.status='passed';console.log('[PASS] '+name);return step.observed;}catch(error){step.status='failed';step.error=error.stack;throw error;}finally{step.finishedAt=new Date().toISOString();save();}};
  let server=new Paper(options,directory,1),founder,depot,enemy,ids,route,initial,cancelled,recurring,siegePlan,peacePlan,delivered,pending;
  const players=async run=>{founder=await connect(mineflayer,{...options,username:'StarWorldMA'},directory,run+'-a');depot=await connect(mineflayer,{...options,username:'StarWorldMB'},directory,run+'-b');enemy=await connect(mineflayer,{...options,username:'StarWorldMC'},directory,run+'-c');};
  const close=async()=>{for(const bot of [founder,depot,enemy])if(bot){bot.end('military acceptance');await bot.finishTranscript();}founder=depot=enemy=null;if(server.child)await server.stop();};
  const snapshot=()=>fixture(server,'mil-snapshot',founder);
  const poll=(predicate,label,timeout=240000)=>waitUntil(async()=>{const s=await snapshot();return predicate(s)?s:null;},timeout,label,()=>server.check());
  const draft=async(kind,target,count=1)=>{const text=await command(founder,`/sw supply draft ${route} ${kind} ${target} 10 ${count} 2 ${ids.line}`,/补给计划 [0-9a-f-]{36} · DRAFT/);return text.match(/补给计划 ([0-9a-f-]{36})/)[1];};
  const confirm=id=>command(founder,'/sw supply confirm '+id,/补给计划 .* · (ACTIVE|PAUSED|DRAINING)/);
  const replay=async(kind,id,outcome)=>{const value=await fixture(server,'mil-replay',founder,kind+' '+id);assert.equal(value.receipt.outcome,outcome);assert.deepEqual(value.before,value.after);return value;};
  const paused=async(id,reason)=>poll(s=>batches(s,id).some(b=>b.state==='TRANSIT'&&reason.test(b.reason)),'cargo pauses: '+reason,60000);
  const freeze=async(id,action,reason)=>{
    const intervention=await fixture(server,action,founder),first=await paused(id,reason),b=batches(first,id)[0];
    const after=await poll(s=>s.period>first.period&&batches(s,id)[0].lastPeriod>first.period,'later paused period',40000);
    assert.equal(batches(after,id)[0].progress,b.progress);assert.equal(stock(after,'bread'),stock(first,'bread'));
    return{intervention,first,after};
  };
  try{
    await stage('isolated Paper starts with three ordinary clients and the public military contract',async()=>{await server.start();await players(1);return{pid:server.child.pid,players:[founder.username,depot.username,enemy.username]};});
    await stage('actual two-city nation deposits explicit physical test goods and registers a finite road',async()=>{
      const setup=await fixture(server,'mil-setup',founder,depot.username+' '+enemy.username),seeds=[];
      for(const bot of [founder,depot,enemy]){server.command('deop '+bot.username);const permissions=await fixture(server,'exp-permissions',bot);assert.equal(permissions.admin,false);assert.equal(permissions.use,true);}
      for(const bot of [founder,depot]){const seed=await fixture(server,'mil-seed',bot);seeds.push(seed);for(const [item,count]of Object.entries(seed.explicitPhysicalTestSeed))await command(bot,'/sw deposit minecraft:'+item+' '+count,new RegExp('已存入 '+count+' minecraft:'+item));}
      for(const [bot,slot]of [[founder,0],[depot,1]]){const from=bot.messages.length;await fixture(server,'exp-corridor-node',bot,slot+' land');await waitUntil(()=>bot.messages.slice(from).some(m=>m.includes('已登记 ')),10000,'road node registered');}
      return{setup,seeds};
    });
    await stage('public Core APIs create a real war battlefield supply line army siege and enemy wall',async()=>{
      ids=await fixture(server,'mil-create-core',founder,enemy.username);initial=await snapshot();assert(initial.army);assert(initial.siege.deployed);assert.equal(initial.line.combatAllowed,true);
      const text=await command(founder,`/sw route create ${initial.depot.id} land ${initial.nodes[0].id},${initial.depotNodes[0].id}`,/商路 [0-9a-f-]{36} ·/);route=text.match(/商路 ([0-9a-f-]{36})/)[1];await command(founder,'/sw route bind '+route,/商路已绑定物理通道/);
      assert.equal(stock(initial,'bread'),128);assert.equal(stock(initial,'arrow'),128);assert.equal(stock(initial,'iron_ingot'),128);return{ids,route,initial};
    });
    await stage('only the current founder may authorize and a draft displays a bounded budget without debiting',async()=>{
      await command(depot,`/sw supply draft ${route} army ${ids.army} 10 1 2 ${ids.line}`,/需要当前国家创始人/);
      cancelled=await draft('army',ids.army);const s=await snapshot();assert.equal(stock(s,'bread'),128);assert.equal(batches(s,cancelled).length,0);assert.deepEqual(plan(s,cancelled).terms.costs,{'minecraft:bread':10});
      await command(depot,'/sw supply confirm '+cancelled,/需要原授权国家创始人/);await confirm(cancelled);await confirm(cancelled);
      const sent=await poll(s=>batches(s,cancelled).length===1,'one confirmed escrow');assert.equal(stock(sent,'bread'),118);return{draft:s,confirmed:sent};
    });
    await stage('a real road gap halts cargo and cancellation obtains a durable terminal receipt before return',async()=>{
      const gap=await freeze(cancelled,'mil-gap',/路面缺失/);await command(founder,'/sw supply cancel '+cancelled,/补给计划 .* · CANCELLING/);
      const s=await poll(s=>plan(s,cancelled)?.state==='CANCELLED','physical cancelled return');assert.equal(stock(s,'bread'),128);assert.equal(batches(s,cancelled).length,1);const b=batches(s,cancelled)[0];assert.equal(b.state,'CANCELLED');assert.equal(b.receipt.outcome,'CANCELLED');
      const proof=await replay('army',b.id,'CANCELLED');return{gap,returned:s,proof};
    });
    await stage('recurring supplies debit one batch and actual Core line disruption pauses all journey progress',async()=>{
      await fixture(server,'mil-road-repair',founder);recurring=await draft('army',ids.army,3);await confirm(recurring);await poll(s=>batches(s,recurring).length===1,'first recurring escrow');return freeze(recurring,'mil-disrupt',/补给线中断/);
    });
    await stage('enemy battlefield control continues the pause after line repair',async()=>{
      await fixture(server,'mil-lose',founder);await fixture(server,'mil-repair',founder);return freeze(recurring,'mil-snapshot',/战场已失守/);
    });
    await stage('missing intermediate national territory continues the pause after battlefield recovery',async()=>{
      await fixture(server,'mil-unclaim',founder);await fixture(server,'mil-retake',founder);return freeze(recurring,'mil-snapshot',/领土|覆盖/);
    });
    await stage('moving the real army invalidates the frozen destination after territory is restored',async()=>{
      await fixture(server,'mil-move',founder);await fixture(server,'mil-reclaim',founder);const result=await freeze(recurring,'mil-snapshot',/补给位置变化/);pending=batches(result.after,recurring)[0];return result;
    });
    await stage('first normal shutdown preserves the escrow and moved target',async()=>{await close();return{pending,clean:true};});
    server=new Paper(options,directory,2);
    await stage('restart restores pending cargo without catching up offline or duplicating the physical debit',async()=>{
      await server.start();await players(2);const s=await paused(recurring,/补给位置变化/);const b=batches(s,recurring)[0];assert.equal(b.id,pending.id);assert.equal(b.progress,pending.progress);assert.equal(batches(s,recurring).length,1);assert.equal(stock(s,'bread'),118);return s;
    });
    await stage('restoring the exact destination delivers three bounded batches through the actual road',async()=>{
      await fixture(server,'mil-return',founder);const s=await poll(s=>plan(s,recurring)?.state==='COMPLETED','three recurring delivered batches');delivered=batches(s,recurring);assert.equal(delivered.length,3);assert.equal(stock(s,'bread'),98);assert.equal(stock(s,'bread','depot'),128);
      const receipts=[];for(const b of delivered){assert.equal(b.state,'DELIVERED');assert.equal(b.receipt.after-b.receipt.before,10);const value=await fixture(server,'mil-receipt',founder,'army '+b.id);assert.equal(value.receipt.after-value.receipt.before,10);receipts.push(value);}
      assert(stock(s,'oak_planks')<stock(initial,'oak_planks'));return{state:s,receipts};
    });
    await stage('consuming supplied army stock then replaying a receipt cannot replenish it a second time',async()=>{
      const depleted=await fixture(server,'mil-deplete',founder,'5'),proof=await replay('army',delivered[0].id,'DELIVERED'),s=await snapshot();assert.equal(stock(s,'bread'),98);assert.equal(batches(s,recurring).length,3);return{depleted,proof,s};
    });
    await stage('a deployed siege receives ten ammunition from exactly twenty arrows and ten iron',async()=>{
      siegePlan=await draft('siege',ids.siege);const preview=await snapshot();assert.deepEqual(plan(preview,siegePlan).terms.costs,{'minecraft:arrow':20,'minecraft:iron_ingot':10});assert.equal(stock(preview,'arrow'),128);await confirm(siegePlan);
      const s=await poll(s=>plan(s,siegePlan)?.state==='COMPLETED','siege ammunition delivered'),b=batches(s,siegePlan)[0];assert.equal(b.receipt.after-b.receipt.before,10);assert.equal(stock(s,'arrow'),108);assert.equal(stock(s,'iron_ingot'),118);assert.equal(stock(s,'arrow','depot'),128);return{preview,state:s,receipt:await fixture(server,'mil-receipt',founder,'siege '+b.id)};
    });
    await stage('the public siege attack consumes ammunition and damages the real bound enemy wall',async()=>{
      const before=await snapshot(),after=await fixture(server,'mil-attack',founder);assert(after.siege.unit.stock<before.siege.unit.stock);assert(after.siege.wall.health<before.siege.wall.health);return{before,after};
    });
    await stage('ending the actual war pauses a new batch and cancellation returns its original goods',async()=>{
      peacePlan=await draft('army',ids.army);await confirm(peacePlan);await poll(s=>batches(s,peacePlan).length===1,'postwar test escrow');const peace=await fixture(server,'exp-peace',founder,enemy.username);const stopped=await paused(peacePlan,/停战或结束|身份.*变化/);assert.equal(stock(stopped,'bread'),88);
      await command(founder,'/sw supply cancel '+peacePlan,/补给计划 .* · CANCELLING/);const returned=await poll(s=>plan(s,peacePlan)?.state==='CANCELLED','postwar cancellation');assert.equal(stock(returned,'bread'),98);return{peace,stopped,returned};
    });
    await stage('second normal shutdown persists consumed ammunition and all terminal receipts',async()=>{await close();return{clean:true};});
    server=new Paper(options,directory,3);
    await stage('third start preserves terminal results and old receipts cannot add consumed army or siege stock',async()=>{
      await server.start();await players(3);const s=await snapshot();assert.equal(plan(s,recurring).state,'COMPLETED');assert.equal(plan(s,siegePlan).state,'COMPLETED');assert.equal(plan(s,peacePlan).state,'CANCELLED');assert.equal(plan(s,cancelled).state,'CANCELLED');assert.equal(stock(s,'bread'),98);assert.equal(stock(s,'arrow'),108);assert.equal(stock(s,'iron_ingot'),118);
      const army=await replay('army',delivered[0].id,'DELIVERED'),siege=await replay('siege',batches(s,siegePlan)[0].id,'DELIVERED'),cancel=await replay('army',batches(s,cancelled)[0].id,'CANCELLED');return{state:s,army,siege,cancel};
    });
    await stage('third server saves all worlds and stops normally',async()=>{await close();return{clean:true};});
    evidence.status='passed';console.log('PASS '+evidence.steps.length+' military stages: '+directory);
  }catch(error){evidence.status='failed';evidence.error=error.stack;console.error(error.stack+'\n'+server.lines.slice(-25).join('\n'));process.exitCode=1;}
  finally{try{await close();}catch(error){evidence.cleanupError=error.stack;evidence.status='failed';process.exitCode=1;}evidence.finishedAt=new Date().toISOString();save();fs.writeFileSync(path.join(runtime,'military-acceptance','latest.json'),JSON.stringify({directory,status:evidence.status},null,2)+'\n');}
}
if(require.main===module)main().catch(error=>{console.error(error.stack);process.exitCode=1;});
