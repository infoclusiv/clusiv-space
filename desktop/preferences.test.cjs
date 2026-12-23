const {test}=require("node:test");
const assert=require("node:assert/strict");
const vm=require("node:vm");
const html=require("node:fs").readFileSync(__dirname+"/index.html","utf8");
const section=(start,end)=>html.slice(html.indexOf(start),html.indexOf(end,html.indexOf(start)));
const source=section("function saveViewPreference","const CATEGORY_COLORS")+
  section("function navigateToSection","function isCalendarView")+
  section("document.getElementById(\"note-sort\").onchange","function getFilteredNotes")+
  section('document.querySelectorAll(".layout-btn").forEach((btn)',"const handleSearch")+
  section("repeats.onclick =", 'controls.querySelector("[data-calendar-today]")');

function open(storage,uid="alice"){
  const buttons={};
  const note={},repeats={},state={user:{uid},nav:"HOME",statusByView:{TASKS:"ALL",REMINDERS:"PENDING"}};
  const document={getElementById:id=>id==="note-sort"?note:{},querySelectorAll:key=>[
    buttons[key]={dataset:{},addEventListener(_,fn){this.click=fn}}
  ]};
  const localStorage={getItem:key=>storage.get(key)??null,setItem:(key,value)=>storage.set(key,value)};
  const ctx={document,state,repeats,localStorage,render(){},renderMain(){}};
  vm.runInNewContext(source,ctx);
  ctx.restoreViewPreferences(uid);
  return {...ctx,buttons,note};
}

test("Repeats survives closing and reopening in both states, isolated by user",()=>{
  const storage=new Map();
  open(storage).repeats.onclick();
  const reopened=open(storage);
  assert.equal(reopened.state.showProjections,false);
  assert.equal(open(storage,"bob").state.showProjections,true);
  reopened.repeats.onclick();
  assert.equal(open(storage).state.showProjections,true);
});

test("Inbox layouts, statuses, note order and Home period survive a new session",()=>{
  const storage=new Map(), app=open(storage);
  for(const [view,layout,status] of [["TASKS","CALENDAR","PENDING"],["REMINDERS","BOARD","ALL"]]){
    app.navigateToSection(view);
    const layoutBtn=app.buttons[".layout-btn"], statusBtn=app.buttons[".status-filter"];
    layoutBtn.dataset.layout=layout; layoutBtn.click();
    statusBtn.dataset.status=status; statusBtn.click();
  }
  app.note.onchange({target:{value:"title"}});
  app.saveViewPreference("homeRange","week");
  const next=open(storage);
  assert.equal(next.note.value,"title");
  assert.equal(next.state.homeTaskRange,"week");
  for(const [view,layout,status] of [["REMINDERS","BOARD","ALL"],["TASKS","CALENDAR","PENDING"]]){
    next.navigateToSection(view);
    assert.equal(next.state.layout,layout);
    assert.equal(next.state.statusFilter,status);
  }
});

test("Invalid stored values fall back independently",()=>{
  const storage=new Map();
  const app=open(storage);
  app.saveViewPreference("layout.REMINDERS","CALENDAR");
  app.saveViewPreference("repeats",false);
  storage.set("clusiv.view.v1.alice.noteSort","{");
  const next=open(storage);
  next.navigateToSection("REMINDERS");
  assert.equal(next.state.layout,"LIST");
  assert.equal(next.state.statusFilter,"PENDING");
  assert.equal(next.state.noteSort,"newest");
  assert.equal(next.state.showProjections,false);
});
