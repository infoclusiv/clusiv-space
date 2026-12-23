const {test} = require("node:test");
const assert = require("node:assert/strict");
const html = require("node:fs").readFileSync(__dirname+"/index.html","utf8");
function section(start,end) {
  const i=html.indexOf(start);
  return html.slice(i,html.indexOf(end,i));
}
const code=section("function isOccurrence(","function showToast(")+
  section("const REC_DAYS","let calendarCreateAnchor")+
  section("function calendarDateKey","function calendarDays")+
  section("const CALENDAR_RECURRENCE_FIELDS","async function moveCalendarItem")+
  section("async function updateReminderOrTask","function withPendingCompletion")+
  html.match(/function toDateTimeLocalValue[^]*?\n    }/)[0]+
  section("async function occurrenceIdFor","async function occurrenceRefFor")+
  section("const occurrenceParents","function openReminderDrawer");
function fixture(){
  const elements={};
  const document={querySelector:()=>({}),querySelectorAll:()=>[],getElementById:id=>elements[id]??={
    options:[{}],classList:{toggle:(name,hidden)=>{elements[id].hidden=hidden}}
  }};
  const writes=[];
  const state={user:{uid:"u"},drawer:{},reminders:[]};
  state.tx={get:async id=>({exists:()=>true,data:()=>state.reminders.find(r=>r.id===id)}),update:(id,values)=>writes.push({id,values})};
  const api=new Function("state","document","crypto",code+
    `const ruleField=k=>document.getElementById("rem-"+k);
    const updateWeekUnit=()=>{},renderWeekdayPills=()=>{},syncRecurrenceControls=()=>{};
    const db={}, doc=(...args)=>args.at(-1),serverTimestamp=()=>1,runTransaction=(db,fn)=>fn(state.tx);
    return {updateReminderOrTask,readSchedule,futureSchedule,occurrenceIdFor,matchOccurrence,seriesDescription,showOccurrenceSchedule,itemRecurrenceLabel}`)(state,document,require("node:crypto").webcrypto);
  return {state,elements,writes,...api};
}
const daily={id:"daily",title:"Same",recurrenceType:"DAILY",recurrenceTimes:"08:00,17:00",dateTimeMillis:new Date(2027,1,9,8).getTime()};
const weekly={...daily,id:"weekly",recurrenceType:"WEEKLY",recurrenceDaysOfWeek:"2,4,w2",recurrenceTimes:"2-08:00,4-17:00"};
test("Exact parent, editable schedule and independent occurrence",async()=>{
  const f=fixture();
  const item=Object.freeze({...daily,id:await f.occurrenceIdFor(daily),recurrenceType:"ONCE",recurrenceTimes:""});
  f.state.reminders=[weekly,item,daily];
  assert.equal(await f.matchOccurrence(item,[weekly]),null);
  assert.equal(await f.matchOccurrence({...item,title:"Edited"},[weekly,daily]),daily.id);
  f.state.drawer.editingId=item.id;
  f.showOccurrenceSchedule(item);
  assert.equal(f.elements["recurrence-selector"].hidden,true);
  for(let i=0;i<50 && !f.state.drawer.series;i++)
    await new Promise(resolve=>setTimeout(resolve,5));
  assert.equal(f.elements["recurrence-selector"].hidden,false);
  assert.equal(f.elements["rem-recurrence-type"].value,"DAILY");
  assert.equal(f.elements["rem-recurrence-type"].disabled,false);
  assert.equal(f.elements["rem-recurrence-times"].value,"08:00,17:00");
  f.elements["rem-recurrence-times"].value="10:00";
  f.showOccurrenceSchedule(item);
  assert.equal(f.elements["rem-recurrence-times"].value,"10:00");
  assert.equal(f.itemRecurrenceLabel(item),"Daily · Occurrence");
  f.state.drawer.series=null;
  f.state.reminders=[item];
  f.showOccurrenceSchedule(item);
  assert.match(f.elements["occurrence-rule"].textContent,/unavailable/);
  f.showOccurrenceSchedule(null);
  assert.equal(f.elements["recurrence-selector"].hidden,false);
  assert.equal(f.elements["occurrence-schedule"].hidden,true);
});
test("Recurrence summary includes weekday times, yearly date and holidays",()=>{
  const f=fixture();
  assert.equal(f.seriesDescription(weekly),"Every 2 weeks · Monday at 08:00 · Wednesday at 17:00");
  assert.equal(f.seriesDescription({...daily,recurrenceType:"MONTHLY",recurrenceDaysOfWeek:"m12",recurrenceDayOfMonth:9,includeOnHolidays:false}),"Yearly · February 9 · 08:00, 17:00 · Excludes holidays");
});

test("Only the series receives the changed rule and next time, with atomic conflict checks",async()=>{
  const f=fixture();
  const series={...daily,userId:"u",includeOnHolidays:true,completed:false};
  const item={...series,id:await f.occurrenceIdFor(series),recurrenceType:"ONCE",recurrenceTimes:""};
  f.state.reminders=[series,item];
  const initial={recurrenceType:"DAILY",recurrenceTimes:"08:00,17:00",recurrenceDaysOfWeek:"",recurrenceDayOfMonth:0,includeOnHolidays:true};
  assert.equal(f.futureSchedule(series,item,initial,initial),null);
  const edit=f.futureSchedule(series,item,initial,{...initial,recurrenceTimes:"08:00,11:00"},item.dateTimeMillis);
  assert.equal(edit.patch.dateTimeMillis,new Date(2027,1,9,11).getTime());
  await f.updateReminderOrTask(item.id,item,{},edit);
  assert.deepEqual(f.writes.map(w=>w.id),[series.id]);
  f.writes.length=0;
  f.state.reminders=[{...series,title:"Changed elsewhere"},item];
  await assert.rejects(f.updateReminderOrTask(item.id,item,{title:"Local edit"},edit),/changed/);
  assert.equal(f.writes.length,0);
  f.state.reminders=[series,item];
  await f.updateReminderOrTask(item.id,item,{title:"Local edit"},edit);
  assert.deepEqual(f.writes[1].values,{title:"Local edit",updatedAt:1});
});
