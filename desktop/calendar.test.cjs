const {test}=require("node:test");
const assert=require("node:assert/strict");
const vm=require("node:vm");
const html=require("node:fs").readFileSync(__dirname+"/index.html","utf8");
const section=(start,end)=>html.slice(html.indexOf(start),html.indexOf(end,html.indexOf(start)));
const source=section("function isCalendarView","function getFilteredNotes")+
  section("function renderMain()", "let calendarCreateAnchor")+
  section("function calendarDateKey","function calendarMovedMillis")+
  section("function renderCalendarView","function homeTaskBounds");

for(const nav of ["CALENDAR","TASKS"]) test(nav+" shows every task in a busy day and excludes reminders",()=>{
  const reminders=Array.from({length:25},(_,i)=>({id:String(i),title:"Entry "+i,
    type:i===0?"REMINDER":"TASK",completed:i%2===0,recurrenceType:"ONCE",
    dateTimeMillis:+new Date(2032,0,8,0,i)}));
  const state={nav,layout:"CALENDAR",statusFilter:"PENDING",search:"",calendarMonth:new Date(2032,0,1),
    calendarMoves:new Set(),showProjections:true,reminders,drawer:{}};
  let click,created;
  const cell={dataset:{calendarDate:"2032-01-08"},addEventListener(_,fn){click=fn}};
  const rect=()=>({top:0});
  const months={children:[null,null,{getBoundingClientRect:rect}],
    querySelectorAll:s=>s==="[data-calendar-date]"?[cell]:[]};
  const scroll={getBoundingClientRect:rect,querySelector:()=>months,addEventListener(){}};
  const main={classList:{toggle(){}},querySelector:()=>main.innerHTML?scroll:null};
  const actions={querySelector:()=>({setAttribute(){}})};
  const ctx={state,document:{getElementById:id=>id==="main-content"?main:actions},
    escapeHtml:String,isOverdue:()=>false,getCategoryColor:()=>"#123456",
    closeCalendarCreate(){},attachCalendarDrag(){},openReminderDrawer(...args){created=args}};
  vm.runInNewContext(source,ctx);
  ctx.renderMain();
  const dates=Array.from(main.innerHTML.matchAll(/data-calendar-date="([^"]+)"/g),m=>m[1]);
  assert.equal(new Set(dates).size,dates.length);
  assert.equal(dates[0],"2031-11-01");
  assert.equal(dates.at(-1),"2032-03-31");
  assert.ok(dates.includes("2032-02-29"));
  assert.doesNotMatch(html,/data-calendar-step/);
  const day=main.innerHTML.split('data-calendar-date="2032-01-08"')[1].split('data-calendar-date=')[0];
  assert.equal(day.match(/data-calendar-open=/g).length,24);
  assert.doesNotMatch(main.innerHTML,/data-calendar-open="0"|data-calendar-expand|Show less/);
  click({target:{closest:()=>null}});
  assert.deepEqual(created,[null,"TASK",+new Date(2032,0,8,9)]);
  state.nav="REMINDERS";
  assert.equal(ctx.isCalendarView(),false);
});
