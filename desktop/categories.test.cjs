const assert = require("node:assert/strict");
const {test} = require("node:test");
const html = require("node:fs").readFileSync(__dirname + "/index.html","utf8");
const js = html.split('<script type="module">')[1].split('</script>')[0];
function section(start, end) {
  const a = js.indexOf(start), b = js.indexOf(end,a);
  assert.ok(a >= 0 && b > a);
  return js.slice(a,b);
}

function fixture() {
  const elements = new Map(), storage = new Map();
  const document = {
    navButtons: [...html.matchAll(/<button [^>]*data-nav="(\w+)"[^>]*aria-label="([^"]+)"/g)]
      .map(([,nav,label])=>({dataset:{nav},classList:{toggle(){}},
        getAttribute:key=>key==="aria-label"?label:null,
        setAttribute(key,value){this[key]=value;}})),
    querySelectorAll(selector){return selector===".nav-item"?this.navButtons:[];},
    createElement: () => ({style:{setProperty(){}}, focus(){}, setAttribute(key,value){this[key]=value;}, append(){}, querySelectorAll:()=>[],
      replaceChildren(...options){ this.options = options; }, showModal(){}, close(){}}),
    getElementById(id) {
      assert.ok(html.includes('id="' + id + '"'), id);
      if (!elements.has(id)) elements.set(id, this.createElement());
      return elements.get(id);
    }
  };
  const state = {user:{uid:"user1"}, statusByView:{}, search:"",
    reminders:[{id:"1",type:"TASK",category:"Orange"}, {id:"2",type:"REMINDER",category:"Orange",completed:true},
      {id:"3",type:"TASK",category:"Work"}],
    preferences:[{id:"categoryPauses",names:[]},{id:"categoryCatalog",names:[]}],
    notes:[{id:"4",category:"Orange"},{id:"5",category:"Journal"}]};
  const mocks = {
    window:{addEventListener(){}},
    state, document, db:{}, confirm:()=>true, closeMobileSidebar(){}, render(){}, isToday:()=>false, isOverdue:()=>false,
    Option:class { constructor(text,value){this.value=value;} },
    localStorage:{getItem:k=>storage.get(k),setItem:(k,v)=>storage.set(k,v)},
    doc:(_,users,uid,scope,id)=>state[scope].find(record=>record.id===id),
    serverTimestamp:()=>42,
    runTransaction:(_,fn)=>fn({
      get:async ref=>({ref,exists:()=>true,data:()=>ref}),
      set:(ref,patch)=>Object.assign(ref,patch),
      update:(ref,patch)=>Object.assign(ref,patch)
    })
  };
  const code = section("const CATEGORY_COLORS","function toDateTimeLocalValue") +
    section("const catalogs =", "function render()") +
    section("function renderSidebar()", "function renderHeader()") +
    "return {defaultNoteCategory,loadPausedCategories,renderSidebar,openWorkCategory,categoryNames,getCategoryColor,manageCategories,saveCategory,categoryEl,loadCatalog,getFilteredNotes,getFilteredReminders,setupCategoryPicker,pickedCategory}";
  return {state, document, ...new Function(...Object.keys(mocks),code)(...Object.values(mocks))};
}

test("Pause survives a reload and a rename, hides work and leaves notes alone",async()=>{
  const f=fixture();
  f.manageCategories("reminders","Orange");
  f.categoryEl("paused").checked=true;
  await f.saveCategory(false);
  f.state.pausedCategories=f.loadPausedCategories("user1");
  assert.ok(f.state.pausedCategories.has("Orange"));
  assert.deepEqual(f.state.preferences[0].names,["Orange"]);
  assert.equal(f.loadPausedCategories("user2").size,0);
  f.openWorkCategory("Work");
  f.renderSidebar();
  assert.equal(f.document.navButtons.find(btn=>btn.dataset.nav==="TASKS").title,"My Tasks (1)");
  assert.deepEqual(f.getFilteredReminders().map(r=>r.id),["3"]);
  f.state.statusFilter="COMPLETED";
  assert.equal(f.getFilteredReminders().length,0);
  assert.equal(f.getFilteredNotes().length,2);
  f.manageCategories("reminders","Orange");
  f.categoryEl("name").value="Home";
  await f.saveCategory(false);
  assert.deepEqual([...f.loadPausedCategories("user1")],["Home"]);
  f.manageCategories("reminders","Home");
  f.categoryEl("paused").checked=false;
  await f.saveCategory(false);
  assert.equal(f.getFilteredReminders().length,1);
  assert.equal(f.state.reminders.length,3);
});

test("Imported and Space categories open on Pending without an aggregate button",()=>{
  const f=fixture();
  f.state.categoryMaps=new Map([["Branding",{color:"#397aed",imported:true}]]);
  f.state.statusFilter="COMPLETED";
  f.openWorkCategory("Branding");
  f.renderSidebar();
  assert.equal(f.state.nav,"CATEGORY");
  assert.equal(f.state.categoryFilter,"Branding");
  assert.equal(f.state.statusFilter,"PENDING");
  assert.deepEqual(f.getFilteredReminders(),[]);
  assert.match(f.document.getElementById("sidebar-categories").innerHTML,/rounded-full/);
  assert.ok(f.categoryNames("reminders").includes("Branding"));
  f.state.statusFilter="COMPLETED";
  f.openWorkCategory("Work");
  assert.equal(f.state.statusFilter,"PENDING");
  assert.deepEqual(f.getFilteredReminders().map(r=>r.id),["3"]);
});

test("New categories persist by account and can be assigned from the picker",async()=>{
  const f=fixture();
  f.manageCategories("reminders",null);
  f.categoryEl("name").value="New project";
  f.categoryEl("color").value="#f97316";
  await f.saveCategory(false);
  assert.equal(f.loadCatalog("user1","reminders").get("New project"),"#f97316");
  assert.equal(f.loadCatalog("user2","reminders").size,0);
  assert.equal(f.state.nav,"CATEGORY");
  f.setupCategoryPicker("rem","reminders",f.state.categoryFilter);
  assert.equal(f.pickedCategory("rem"),"New project");
  assert.deepEqual(f.categoryNames("notes"),["General","Journal","Orange"]);
  assert.ok(!f.categoryNames("reminders").includes("Journal"));
});

test("Rename and delete affect both work types and preserve same-named notes",async()=>{
  const f=fixture();
  f.manageCategories("reminders","Orange");
  f.categoryEl("name").value="Launch";
  f.categoryEl("color").value="#ff7700";
  await f.saveCategory(false);
  assert.equal(f.getCategoryColor("Launch"),"#ff7700");
  assert.deepEqual(f.getFilteredReminders().map(r=>r.type),["TASK"]);
  f.state.statusFilter="COMPLETED";
  assert.deepEqual(f.getFilteredReminders().map(r=>r.type),["REMINDER"]);
  f.state.noteFilter="Orange";
  assert.equal(f.getFilteredNotes().length,1);
  f.manageCategories("reminders","Launch");
  await f.saveCategory(true);
  assert.deepEqual(f.state.reminders.map(r=>r.category),["General","General","Work"]);
  assert.equal(f.state.notes[0].category,"Orange");
  assert.ok(!f.categoryNames("reminders").includes("Launch"));
});

test("Note colors stay independent and duplicate names are rejected",async()=>{
  const f=fixture();
  const original=f.getCategoryColor("Orange");
  f.manageCategories("notes","Orange");
  f.categoryEl("color").value="#ff7700";
  await f.saveCategory(false);
  assert.equal(f.getCategoryColor("Orange","notes"),"#ff7700");
  assert.equal(f.getCategoryColor("Orange"),original);
  f.manageCategories("notes","Orange");
  f.categoryEl("name").value=" journal ";
  await f.saveCategory(false);
  assert.match(f.categoryEl("error").textContent,/already exists/);
});

test("Darkest possible category backgrounds retain 4.5:1 contrast",()=>{
  function light(hex) {
    return hex.match(/../g).reduce((sum,part,i)=>{
      const c=parseInt(part,16)/255;
      return sum+[.2126,.7152,.0722][i]*(c<=.04045?c/12.92:((c+.055)/1.055)**2.4);
    },0);
  }
  for(const [mix,colors] of [[20,["132342"]],[9,["566983","526079","ac2434","982f36","334155","475569","58677b"]]]) {
    assert.ok(html.includes("var(--accent-color) "+mix+"%,white"));
    const bg=Math.floor(255*(1-mix/100)).toString(16).repeat(3);
    for(const color of colors) assert.ok((light(bg)+.05)/(light(color)+.05)>=4.5,color);
  }
});

test("Category notes use the active category, preserve global filters and sort search results",()=>{
  const f=fixture();
  f.state.noteFilter="Journal";
  f.state.notes.push({id:"6",category:"Orange",title:"Alpha",createdAtMillis:20,content:"Plan"},
    {id:"7",category:"Orange",title:"Beta plan",createdAtMillis:10},{id:"8"});
  const ids=()=>f.getFilteredNotes().map(n=>n.id);
  f.openWorkCategory("Orange");
  f.state.statusFilter="NOTES";
  assert.equal(f.defaultNoteCategory(),"Orange");
  f.state.search="PLAN";
  assert.deepEqual(ids(),["6","7"]);
  f.state.noteSort="oldest";
  assert.deepEqual(ids(),["7","6"]);
  f.state.noteSort="title";
  assert.deepEqual(ids(),["6","7"]);
  f.openWorkCategory("General");
  f.state.statusFilter="NOTES";
  assert.deepEqual(ids(),["8"]);
  f.openWorkCategory("Work");
  f.state.statusFilter="NOTES";
  assert.deepEqual(ids(),[]);
  assert.equal(f.defaultNoteCategory(),"Work");
  f.state.nav="NOTES";
  assert.deepEqual(ids(),["5"]);
  assert.equal(f.defaultNoteCategory(),"Journal");
});
