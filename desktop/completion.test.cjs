const {test} = require("node:test");
const assert = require("node:assert/strict");
const vm = require("node:vm");
const html = require("node:fs").readFileSync(__dirname + "/index.html", "utf8");
const section = (a,b) => html.slice(html.indexOf(a), html.indexOf(b,html.indexOf(a)));
const code = section("function isActiveSeries", "function recurrenceLabel") +
  section("const pendingCompletions =", "onAuthStateChanged(auth,") +
  section("function withPendingCompletion", "async function removeReminderOrTask");

function setup(completed = false) {
  const initial = ["TASK","REMINDER"].map((type,i) => ({
    id:String(i), type, completed, userId:"user", recurrenceType:"ONCE"
  }));
  const state = {user:{uid:"user"}, reminders:initial, drawer:{}};
  const writes=[], errors=[], frames=[];
  const ctx = {state, db:{}, Timestamp:{fromMillis:time=>time}, doc:(...args)=>args.at(-1), serverTimestamp:()=>0,
    readRule:()=>({}), showToast:msg=>errors.push(msg),
    render:()=>frames.push(state.reminders.map(r=>r.completed)),
    runTransaction:(db,fn)=>new Promise((resolve,reject)=>writes.push({
      reject, finish:(current)=>resolve(fn({
        get:async id=>({exists:()=>true,data:()=>current || initial[id]}),
        update:(id,patch)=>assert.equal(patch.completed,!initial[id].completed)
      }))
    }))
  };
  vm.runInNewContext(code,ctx);
  const click=(id,timeStamp,clientY=10)=>ctx.handleCompletionClick({
    detail:1,clientX:10,clientY,timeStamp,stopPropagation(){},
    currentTarget:{dataset:{toggleId:String(id)}}
  });
  return {state,initial,ctx,click,writes,errors,frames};
}

for (const completed of [true,false]) {
  test("Immediate " + (completed?"reopen":"completion") + " survives stale snapshots", async()=>{
    const {ctx,state,click,initial,writes,frames,errors}=setup(completed);
    const first=click(0,100);
    assert.deepEqual(frames,[[!completed,completed]]);
    state.reminders=initial.map(ctx.withPendingCompletion);
    assert.equal(state.reminders[0].completed,!completed);
    await click(1,320,12);
    await click(0,650);
    assert.equal(writes.length,1);
    const second=click(1,700,75);
    assert.equal(writes.length,2);
    writes[1].finish();
    await second;
    writes[0].finish();
    await first;
    assert.deepEqual(errors,[]);
    assert.deepEqual(state.reminders.map(r=>r.completed),[!completed,!completed]);
  });
}
test("A failed write restores the latest snapshot and permits retry",async()=>{
  const {ctx,state,click,writes,initial,errors}=setup();
  const first=click(0,100);
  const remote={...initial[0],title:"Edited elsewhere"};
  state.reminders=[ctx.withPendingCompletion(remote),initial[1]];
  writes[0].finish(remote);
  await first;
  assert.match(errors[0],/another device/);
  assert.deepEqual(state.reminders[0],remote);
  const retry=click(0,800);
  writes[1].reject(new Error("offline"));
  await retry;
  assert.match(errors[1],/offline/);
  assert.deepEqual(state.reminders[0],remote);
});
test("A second click on a replacement row is ignored even after a fast commit",async()=>{
  const {click,writes,state}=setup();
  const first=click(0,100);
  writes[0].finish();
  await first;
  await click(1,250);
  assert.equal(state.reminders[1].completed,false);
  assert.equal(writes.length,1);
});


test("Completed reminders use completion order and a rolling three-day window",()=>{
  const ctx={pendingCompletions:new Map(),localStorage:{setItem(){}}};
  vm.runInNewContext(section("let completionTimes =", "const folderIcon ="),ctx);
  const hour=3600000, now=100*hour;
  const make=(id,age,due)=>({id,type:"REMINDER",completed:true,dateTimeMillis:due,updatedAt:{toMillis:()=>now-age*hour}});
  const items=[make("old",73,now),make("boundary",72,now),make("new",1,0),make("middle",12,now+hour)];
  const sync=()=>ctx.trackCompletionTimes("user",{metadata:{},forEach:fn=>items.forEach(item=>fn({id:item.id,data:()=>item}))});
  const ids=()=>ctx.recentCompletedReminders(items,now).map(r=>r.id);
  sync();
  assert.deepEqual(ids(),["new","middle","boundary"]);
  items[0]=make("old",0,now);
  sync();
  assert.deepEqual(ids(),["new","middle","boundary"]);
  items[0].completed=false;
  sync();
  items[0].completed=true;
  sync();
  assert.deepEqual(ids(),["old","new","middle","boundary"]);
  assert.deepEqual(items.map(r=>r.id),["old","boundary","new","middle"]);
});

const crypto = require("node:crypto");
function seriesSetup(type,rule={}) {
  const {ctx,state}=setup();
  Object.assign(ctx,{TextEncoder,crypto:crypto.webcrypto});
  vm.runInNewContext(section("const REC_DAYS","let calendarCreateAnchor")+
    section("function calendarDateKey","function calendarDays"),ctx);
  const item={id:"series",userId:"user",type,completed:false,recurrenceType:"DAILY",
    dateTimeMillis:new Date(2032,0,5,17,30).getTime(),recurrenceTimes:"17:30,19:00",...rule};
  state.reminders=[...state.reminders,item];
  const writes=[];
  ctx.runTransaction=(_,fn)=>fn({
    get:async id=>({exists:()=>id===item.id,data:()=>{const {id,...data}=item; return data}}),
    set:(id,data)=>writes.push({id,data}),update:(id,data)=>writes.push({id,data})
  });
  return {ctx,item,state,writes};
}
for(const type of ["TASK","REMINDER"]) {
  test(type+" can be checked early without completing the series or earlier rows",async()=>{
    const {ctx,item,state,writes}=seriesSetup(type);
    const operation=ctx.toggleReminderComplete(item);
    const next=new Date(2032,0,5,19).getTime();
    assert.equal(state.reminders.find(r=>r.id===item.id).dateTimeMillis,next);
    await operation;
    assert.equal(writes.length,2);
    assert.equal(writes[0].id,"occ_"+crypto.createHash("sha256").update("series:"+item.dateTimeMillis).digest("hex"));
    assert.equal(writes[0].data.completed,true);
    assert.equal(writes[0].data.recurrenceType,"ONCE");
    assert.equal(writes[0].data.dateTimeMillis,item.dateTimeMillis);
    assert.equal(writes[1].id,item.id);
    assert.equal(writes[1].data.dateTimeMillis,next);
    assert.equal(writes[1].data.completed,undefined);
    assert(state.reminders.every(r=>!r.completed));
  });
}
test("Advance from the selected date, respecting weeks, month ends and holidays",()=>{
  const {ctx,item}=seriesSetup("TASK",{recurrenceTimes:""});
  const at=(m,d)=>+new Date(2032,m-1,d,17,30);
  assert.equal(ctx.nextSeriesTime({...item,recurrenceType:"WEEKLY",recurrenceDaysOfWeek:"2,w2"}),at(1,19));
  assert.equal(ctx.nextSeriesTime({...item,recurrenceType:"MONTHLY",dateTimeMillis:at(1,31),recurrenceDayOfMonth:31}),at(2,29));
  assert.equal(ctx.nextSeriesTime({...item,dateTimeMillis:at(12,24),includeOnHolidays:false}),at(12,26));
});
test("Series conflict rolls back the advance without writing an occurrence",async()=>{
  const {ctx,item,state,writes}=seriesSetup("REMINDER");
  ctx.runTransaction=(_,fn)=>fn({get:async()=>({exists:()=>true,data:()=>({...item,dateTimeMillis:item.dateTimeMillis+1})})});
  await assert.rejects(ctx.toggleReminderComplete(item),/another device/);
  assert.equal(state.reminders.find(r=>r.id===item.id).dateTimeMillis,item.dateTimeMillis);
  assert.equal(writes.length,0);
});
test("Home renders enabled checkboxes for upcoming recurring tasks and reminders",()=>{
  for (const type of ["TASK","REMINDER"]) {
    const {ctx,item}=seriesSetup(type);
    Object.assign(ctx,{escapeHtml:String,formatDateTime:String,getCategoryColor:()=>"#123456",
      itemRecurrenceLabel:()=>"Daily"});
    vm.runInNewContext(section("function isOverdue","function isOccurrence")+
      section("function mountRows","function renderBoardView"),ctx);
    let click;
    const button={addEventListener(name,fn){if(name==="click") click=fn}};
    const target={querySelectorAll:selector=>selector===".toggle-btn"?[button]:[]};
    ctx.mountRows(target,[item],"",true);
    const tag=target.innerHTML.match(/<button[^>]*data-toggle-id="series"[^>]*>/)[0];
    assert.doesNotMatch(tag,/disabled/);
    assert.equal(click,ctx.handleCompletionClick);
  }
});
