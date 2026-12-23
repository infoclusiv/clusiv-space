const {test}=require("node:test");
const assert=require("node:assert/strict");
const vm=require("node:vm");
const html=require("node:fs").readFileSync(__dirname+"/index.html","utf8");
const section=(a,b)=>html.slice(html.indexOf(a),html.indexOf(b,html.indexOf(a)));

function fixture(){
  const nodes={}, writes=[];
  const state={drawer:{},nav:"CATEGORY",categoryFilter:"Gravity",search:"",statusFilter:"PENDING",user:{uid:"owner"},
    projects:[{id:"a",name:"Analytics",category:"Gravity"},{id:"b",name:"Other",category:"Home"}],
    reminders:["a","b","", "a",""].map((projectId,i)=>({id:i,projectId,category:"Gravity",
      completed:i===3,type:i===4?"REMINDER":"TASK"}))};
  const document={getElementById(id){return nodes[id]??={addEventListener(){},replaceChildren(...items){this.options=items}}}};
  const ctx={state,document,workCategory:i=>i.category,pickedCategory:()=>state.categoryFilter,
    Option:class{constructor(text,value){this.value=value}},db:{},collection:(_,users,uid,key)=>key,
    addDoc:async(key,data)=>{writes.push({key,data});return {id:"new"}},serverTimestamp:()=>1};
  vm.runInNewContext(section("const folderIcon =","function subscribeRealtime")+
    section("function isCalendarView","function defaultNoteCategory")+
    section("async function createReminderOrTask","async function updateReminderOrTask"),ctx);
  return {ctx,state,nodes,writes};
}

test("Project filter leaves reminders visible and applies to both task tabs",()=>{
  const {ctx,state}=fixture();
  const ids=()=>ctx.getFilteredReminders().map(r=>r.id);
  assert.deepEqual(ids(),[0,1,2,4]);
  state.projectId="a";
  assert.deepEqual(ids(),[0,4]);
  state.statusFilter="COMPLETED";
  assert.deepEqual(ids(),[3]);
  state.nav="TASKS";state.statusFilter="PENDING";
  assert.deepEqual(ids(),[0,1,2,4]);
});

test("Task picker and writes respect category and item type",async()=>{
  const {ctx,nodes,writes}=fixture();
  nodes["rem-type"].value="TASK";
  ctx.fillProjectPicker("a");
  assert.deepEqual(nodes["task-project"].options.map(o=>o.value),["","a"]);
  assert.equal(nodes["task-project"].value,"a");
  ctx.fillProjectPicker("b");
  assert.equal(nodes["task-project"].value,"");
  for(const type of ["TASK","REMINDER"]) await ctx.createReminderOrTask({type,title:"Test",category:"Gravity",projectId:"a"});
  assert.equal(writes[0].data.projectId,"a");
  assert.equal("projectId" in writes[1].data,false);
});
