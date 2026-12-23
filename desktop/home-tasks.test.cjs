const fs=require('node:fs'), vm=require('node:vm'), assert=require('node:assert/strict');
const {test}=require('node:test');
const html=fs.readFileSync(__dirname+'/index.html','utf8');
const source=html.slice(html.indexOf('function homeTaskBounds'),html.indexOf('function renderListView'));
test('Home task periods use local calendar boundaries across New Year',()=>{
  const ctx={};
  vm.runInNewContext(source,ctx);
  const today=new Date(2025,11,31,16);
  for(const [range,first,end] of [['today',31,32],['twoDays',31,33],['week',28,35],['month',1,32]]){
    assert.deepEqual([...ctx.homeTaskBounds(range,today)],[first,end].map(d=>+new Date(2025,11,d)));
  }
});
test('Changing the Home period only updates pending tasks and leaves project results intact',()=>{
  const elements={}, container={querySelector(id){return elements[id]??={addEventListener(type,fn){this[type]=fn}}}};
  const ctx={state:{homeTaskRange:'twoDays'},saveViewPreference(name,value){
    assert.equal(name,"homeRange"); assert.equal(value,"today");
  },mountRows(el,items){el.items=items}};
  vm.runInNewContext(source,ctx);
  const task=d=>({type:'TASK',dateTimeMillis:new Date().setHours(24*d,0,0,0)});
  const items=[task(-1),task(0),task(1),task(2),{...task(0),completed:true},{...task(1),type:'REMINDER'}];
  ctx.renderHomeView(container,items);
  const list=elements['#home-tasks'], range=elements['#home-task-range'];
  assert.deepEqual(list.items,items.slice(1,3));
  range.value='today';
  range.change();
  assert.deepEqual(list.items,[items[1]]);
  assert.deepEqual(elements['#home-reminders'].items,[items[5]]);
  ctx.renderHomeView(container,items);
  assert.deepEqual(list.items,[items[1]]);
  ctx.renderHomeView(container,items,true);
  assert.deepEqual(list.items,items.slice(0,5));
  assert(!container.innerHTML.includes('home-task-range'));
});

test("Home import creates 11 Monday tasks and retries without duplicating existing tasks",async()=>{
  const records=new Map(), state={user:{uid:"account"}};
  const ctx={state,db:{},collection:()=>({}),doc:(_,id)=>id,serverTimestamp:()=>42,
    getDocsFromServer:async()=>({docs:[...records.values()].map(data=>({data:()=>data}))}),
    runTransaction:(_,fn)=>fn({get:async id=>({ref:id,exists:()=>records.has(id)}),set:(id,data)=>records.set(id,data)}),
    render(){},showToast:(_,kind)=>assert.notEqual(kind,"error"),confirm:()=>true,localStorage:{setItem(){}}};
  vm.runInNewContext(html.slice(html.indexOf("const mondayHomeTasks"),html.indexOf("function renderMain()")),ctx);
  assert.equal(ctx.mondayAtEight(new Date(2026,11,18)),+new Date(2026,11,21,8));
  assert.equal(ctx.mondayAtEight(new Date(2026,11,21,9)),+new Date(2026,11,28,8));
  await ctx.importMondayTasks({});
  await ctx.importMondayTasks({});
  assert.equal(records.size,11);
  for(const item of records.values()){
    assert.equal(item.type,"TASK");
    assert.equal(item.category,"Home");
    assert.equal(item.recurrenceType,"WEEKLY");
    assert.equal(item.recurrenceDaysOfWeek,"2");
    assert.equal(item.recurrenceTimes,"2-08:00");
    assert.equal(new Date(item.dateTimeMillis).getDay(),1);
    assert.equal(new Date(item.dateTimeMillis).getHours(),8);
  }
  assert.equal(ctx.missingHomeTasks([{type:"TASK",category:"Home",title:" tomar ENSURE "}]).length,10);
  assert.equal(ctx.missingHomeTasks([{type:"REMINDER",category:"Home",title:"Tomar Ensure"}]).length,11);
});

test("Home shows one Tomorrow divider before the first task and reminder due tomorrow",()=>{
  const elements={};
  const container={querySelector(id){return elements[id]??={querySelectorAll:()=>[],addEventListener(){}}}};
  const ctx={state:{homeTaskRange:"twoDays"},isOverdue:()=>false,getCategoryColor:()=>"#123456",
    reminderDeadline:()=>"",isActiveSeries:()=>false,escapeHtml:String,dueDateMarkup:()=>"",itemRecurrenceLabel:()=>"Once"};
  vm.runInNewContext(source+html.slice(html.indexOf("function websiteUrl"),html.indexOf("function renderBoardView")),ctx);
  const items=["TASK","REMINDER"].flatMap(type=>[0,24,35,48].map(hour=>({
    id:type+hour,type,dateTimeMillis:new Date().setHours(hour,0,0,0)
  })));
  ctx.renderHomeView(container,items);
  for(const [type,id] of [["TASK","#home-tasks"],["REMINDER","#home-reminders"]]){
    const markup=elements[id].innerHTML;
    assert.equal(markup.match(/class="tomorrow-divider"/g).length,1);
    assert(markup.indexOf(type+"0")<markup.indexOf(">Tomorrow<"));
    assert(markup.indexOf(">Tomorrow<")<markup.indexOf(type+"24"));
  }
  ctx.renderHomeView(container,items,true);
  for(const id of ["#home-tasks","#home-reminders"]) assert.doesNotMatch(elements[id].innerHTML,/tomorrow-divider/);
  ctx.renderHomeView(container,items.filter(item=>item.id.endsWith("0")));
  for(const id of ["#home-tasks","#home-reminders"]) assert.doesNotMatch(elements[id].innerHTML,/tomorrow-divider/);
});
