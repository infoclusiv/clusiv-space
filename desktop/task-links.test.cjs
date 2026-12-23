const {test}=require("node:test");
const assert=require("node:assert/strict");
const vm=require("node:vm");
const html=require("node:fs").readFileSync(__dirname+"/index.html","utf8");
const section=(a,b)=>html.slice(html.indexOf(a),html.indexOf(b,html.indexOf(a)));
const ctx={URL,getCategoryColor:()=>"#123456",isOverdue:()=>false,isActiveSeries:()=>false,
  reminderDeadline:()=>"",dueDateMarkup:()=>"",itemRecurrenceLabel:()=>"Once"};
vm.runInNewContext(section("function escapeHtml","function getCategoryColor")+
  section("function websiteUrl","function renderBoardView"),ctx);

test("Explicit link survives editing and takes priority over existing links",()=>{
  const text="Read https://example.org/first.";
  const saved=ctx.taskDescription(text,"example.com/report?a=1&b=2#section");
  const details=ctx.taskDetails(saved);
  assert.equal(details.text,text);
  assert.equal(ctx.homeTaskLink(details).href,"https://example.com/report?a=1&b=2#section");
  assert.equal(ctx.homeTaskLink(ctx.taskDetails(text)).href,"https://example.org/first");
  assert.equal(ctx.taskDetails(ctx.taskDescription("","www.example.org")).text,"");
  assert.throws(()=>ctx.taskDescription("a".repeat(1999),"example.org"));
});

test("Website validation rejects invalid and non-web links",()=>{
  for(const link of ["javascript:alert(1)","file:///test","data:text/html,test","ftp://example.org","not a URL","https://user@example.com"])
    assert.equal(ctx.websiteUrl(link),null);
});

test("Only Home tasks with a link get a separate new-tab action",()=>{
  const item={id:"a",title:"Report",type:"TASK",description:"Link: https://example.org/?a=1&b=2"};
  let click,opened=0;
  const row={dataset:{id:"a"},addEventListener(_,fn){click=fn}};
  const target={querySelectorAll:q=>q===".item-row"?[row]:[]};
  ctx.state={reminders:[item]};
  ctx.openReminderDrawer=()=>opened++;
  ctx.mountRows(target,[item],"",true,true);
  assert.match(target.innerHTML,/href="https:\/\/example.org\/\?a=1&amp;b=2" target="_blank" rel="noopener noreferrer"/);
  click({target:{closest:q=>q===".task-link"}});
  assert.equal(opened,0);
  click({target:{closest:()=>null}});
  assert.equal(opened,1);
  for(const [data,home] of [[item,false],[{...item,type:"REMINDER"},true],[{...item,description:""},true]]){
    ctx.mountRows(target,[data],"",true,home);
    assert.doesNotMatch(target.innerHTML,/task-link/);
  }
});
