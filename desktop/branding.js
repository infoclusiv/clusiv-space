/* Local, account-scoped map. The original Data IDs are preserved, even for
   notes owned by one category and linked to a concept in another. */
function mobileMapNotes(data, category) {
  const notes = new Map();
  for (const item of data.items) {
    if (item.type !== "note") continue;
    const links = (item.links || []).map(link => [link.title,link.url].filter(Boolean).join("\n"));
    const tasks = (item.note_tasks || []).map(t => (t.done ? "☑ " : "☐ ") + t.title);
    notes.set(item.id, {id:item.id,title:item.title || "",
      content:[item.comment,...links,...tasks].filter(Boolean).join("\n\n"),
      images:(item.images || []).map(i => i.data_url).filter(Boolean)});
  }
  const native = new Set([...data.categories,...data.concepts].flatMap(n => n.space_note_ids || []));
  const text = JSON.stringify({category,notes:[...notes.values()],native:[...native]});
  // Keep UTF-8 documents below Firestore's size limit without splitting a surrogate pair.
  const parts = [];
  for (let start=0; start<text.length;) {
    let end = Math.min(start+300000,text.length);
    if (/[\uD800-\uDBFF]/.test(text[end-1])) end--;
    parts.push(text.slice(start,end));
    start=end;
  }
  if (parts.length>40 || new TextEncoder().encode(text).length>9000000) throw Error("Map too large");
  return parts.map(payload => ({revision:data.revision,count:parts.length,payload}));
}
if (typeof module !== "undefined") module.exports = mobileMapNotes;
if (typeof window !== "undefined") window.createBrandMap = function(initial, host) {
  const {state, api, escapeHtml: esc, showToast} = host;
  const label = host.label || initial.categories.find(c=>c.id===initial.root).name;
  const icons = {
    archive:"M3 4h18v5H3zM5 9v11h14V9M10 13h4",
    tag:"M3 3h9l9 9-9 9-9-9z M8 7a1 1 0 1 0 0 2 1 1 0 1 0 0-2",
    trash:"M4 6h16M9 6V3h6v3M6 6l1 15h10l1-15M10 10v7m4-7v7",
    folder:"M3 6V4h7l2 3h9v13H3z", note:"M5 3h10l4 4v14H5z M9 11h6m-6 4h5",
    link:"M9 15l6-6M8 10l-3 3a4 4 0 005.7 5.7l3-3M16 14l3-3a4 4 0 00-5.7-5.7l-3 3",
    plus:"M5 12h14M12 5v14", minus:"M5 12h14", close:"M6 6l12 12M6 18L18 6",
    edit:"M4 20l1-5L17 3l4 4L9 19zM14 6l4 4", fit:"M3 9V3h6m6 0h6v6M3 15v6h6m6 0h6v-6",
    cursor:"M5 3l15 10-7 1-4 6z", back:"M20 12H4l7-7m-7 7l7 7",
    bell:"M5 17h14l-2-4V9a5 5 0 10-10 0v4zM10 20q2 2 4 0",
    task:"M3 3h18v18H3zM7 12l3 3 7-7", plane:"M3 8l9-5 9 5-9 5zM3 12l9 5 9-5M3 16l9 5 9-5",
    panel:"M3 4h18v16H3zM14 4v16", full:"M3 9V3h6m12 12v6h-6M3 3l6 6m6 6l6 6"
  };
  const icon = key => `<svg viewBox="0 0 24 24" aria-hidden="true"><path d="${icons[key]}"/></svg>`;
  const btn = (action,label,key) => `<button class="bm-icon" data-act="${action}" title="${label}" aria-label="${label}">${icon(key)}</button>`;
  const el = document.createElement("div");
  el.id = "brand-space";
  el.innerHTML = `<section id="brand-canvas" tabindex="0" aria-label="${esc(label)} concept map">
    <div id="brand-world"></div>
    <div class="bm-bar bm-unlinked" hidden><button data-act="unlinked"></button></div>
    <div class="bm-selection" hidden></div>
    <div class="bm-context" hidden role="menu"></div>
    <div class="bm-bar bm-tools"><button data-act="tags">${icon("tag")} Tags</button><button data-act="archived">Archive</button></div>
    <div class="bm-bar bm-expand">${btn("panel","Toggle details","panel")}${btn("full","Full screen","full")}</div>
    <div class="bm-bar bm-zoom">${btn("out","Zoom out","minus")}<button data-act="reset" title="Reset zoom"></button>${btn("in","Zoom in","plus")}${btn("fit","Fit map","fit")}</div>
    <div class="bm-tag">${esc(label)} · Concept Map</div>
    </section><aside class="bm-panel" aria-label="Selection details"></aside>
    <dialog><button class="bm-text" data-act="dismiss">Close image</button><img alt="Note attachment"></dialog>`;
  const $ = s => el.querySelector(s);
  const world=$("#brand-world"), canvas=$("#brand-canvas"), panel=$("aside");
  let doc=initial, current=doc.root, page="summary", detail=null, nodes, selected, zoom=1, tx=0, ty=0;
  const picked=new Set();
  let spaceHeld=false, drag=null, autoFit=true, busy=false, disposed=false, query="";
  const title = n => n.name || n.title || n.comment?.trim().split("\n")[0] || "Untitled";
  const category = n => !n.category_id;
  const nodeIcon = n => category(n) ? "folder" : (n.primary_note_id || n.space_note_ids?.length || n.linked_note_ids?.length) ? "note" : "plane";
  const tagFilters=new Set(), staged=new Map();
  let tagMode="filter", matchMode="any", tagSearch="", deleting="", creating=false;
  let catalog=[], tagsByNode=new Map();
  const cleanTag=value=>value.trim().replace(/\s+/g," ");
  const keyOf=value=>cleanTag(value).toLowerCase();
  function indexTags(){
    const all=new Map(), notes=new Map(doc.items.map(item=>[item.id,item]));
    for(const record of [doc,...nodes.values(),...notes.values()]){
      for(const t of record.tags||[]) if(!all.has(keyOf(t))) all.set(keyOf(t),cleanTag(t));
    }
    catalog=[...all.values()].sort((a,b)=>a.localeCompare(b,"en",{sensitivity:"base"}));
    tagsByNode=new Map();
    for(const n of nodes.values()){
      const related=[n.primary_note_id,...(n.linked_note_ids||[])].map(id=>notes.get(id)).filter(Boolean);
      const tags=new Set([n,...related].flatMap(item=>(item.tags||[]).map(keyOf)));
      tagsByNode.set(n.id,[...tags].map(k=>all.get(k)));
    }
  }
  function badge(tag){
    let hash=0;
    for(const c of keyOf(tag)) hash=(hash*31+c.charCodeAt(0))>>>0;
    return `<span class="bm-chip tone-${hash%7}" title="${esc(tag)}">${esc(tag)}</span>`;
  }
  const filterActive=()=>tagFilters.size>0||matchMode==="empty";
  function highlighted(n){
    const tags=tagsByNode.get(n.id);
    if(matchMode==="empty")return !tags.length;
    const any=tags.some(t=>tagFilters.has(t));
    return matchMode==="missing"?!any:any;
  }
  const mapTargets=()=>[...nodes.values()].filter(n=>!n.hidden&&n.id!==doc.root);
  function tagPanel(){
    const assign=tagMode==="assign", ids=targetIds();
    const button=(action,text,disabled=false)=>`<button type="button" data-tag-action="${action}" ${disabled?"disabled":""}>${text}</button>`;
    panel.innerHTML=`<section class="bm-tags">
      <div class="bm-line"><h3>${icon("tag")} Tags</h3>${button("close","Close")}</div>
      <p class="bm-muted">${assign?"Check to add, uncheck to remove. A dash means only some have this tag.":"Highlight matching nodes without hiding the rest of the map."}</p>
      <div class="bm-tabs">${button("filter","Highlight map")}${button("assign","Tag selection ("+ids.length+")",!ids.length)}</div>
      ${assign?`<div class="bm-scope">${ids.length===1?esc(title(nodes.get(ids[0]))):ids.length+" nodes"} · including linked notes</div>`:`
        <label class="bm-mode">Show<select aria-label="Highlight rule">
          <option value="any">With any selected tag</option><option value="missing">Without selected tags</option><option value="empty">Untagged only</option>
        </select></label>`}
      <input type="search" aria-label="Search tags" placeholder="Search tags…">
      <div class="bm-options"></div>
      <p class="bm-muted bm-count" role="status"></p>
      <div class="bm-line">${button("new","+ New tag")}${assign?button("discard","Discard changes",!staged.size):button("clear","Clear filter",!filterActive()&&matchMode==="any")}</div>
      ${creating?`<div class="bm-confirm"><input maxlength="48" aria-label="New tag name" placeholder="Tag name">
        <p class="bm-muted" role="alert"></p><div class="bm-line">${button("cancel","Cancel")}${button("create","Create tag",true)}</div></div>`:""}
      ${deleting?`<div class="bm-confirm">Delete <strong>${esc(deleting)}</strong> from all ${esc(label)} nodes and notes on this PC?
        <div class="bm-line">${button("cancel","Cancel")}${button("delete","Delete tag")}</div></div>`:""}
      ${assign?button("apply","Apply changes",!staged.size):""}
      <p class="bm-error" role="alert"></p>
    </section>`;
    const active=a=>panel.querySelector('[data-tag-action="'+a+'"]');
    active(tagMode).setAttribute("aria-pressed","true");
    if(!assign){
      const select=panel.querySelector("select");
      select.value=matchMode;
      select.onchange=()=>{matchMode=select.value;if(matchMode==="empty")tagFilters.clear();draw();tagPanel();};
    }
    const search=panel.querySelector('input[type=search]');
    search.value=tagSearch;
    function rows(){
      const visible=mapTargets();
      const list=panel.querySelector(".bm-options");
      const scroll=list.scrollTop;
      list.replaceChildren();
      catalog.forEach((t,i)=>{
        if(!keyOf(t).includes(keyOf(tagSearch)))return;
        const targets=assign?ids:visible.map(n=>n.id);
        const total=targets.length;
        const original=targets.filter(id=>tagsByNode.get(id).includes(t)).length;
        const count=assign&&staged.has(t)?(staged.get(t)?total:0):original;
        const row=document.createElement("div");
        row.innerHTML=`<label><input type="checkbox">${badge(t)}<small>${count}${assign?"/"+total:""}</small></label>
          <button type="button" data-remove-tag="${i}" aria-label="Delete tag ${esc(t)}" title="Delete tag from ${esc(label)}">${icon("trash")}</button>`;
        const check=row.querySelector("input");
        check.checked=assign?count===total:tagFilters.has(t);
        check.indeterminate=assign&&count>0&&count<total;
        check.disabled=!assign&&matchMode==="empty";
        check.onchange=()=>{
          if(assign){
            if(check.checked?original===total:original===0) staged.delete(t);
            else staged.set(t,check.checked);
          }else{
            if(check.checked) tagFilters.add(t);else tagFilters.delete(t);
            draw();
          }
          rows();
          list.querySelector('[data-remove-tag="'+i+'"]').parentElement.querySelector("input").focus({preventScroll:true});
        };
        list.append(row);
      });
      if(!list.childElementCount)list.textContent=catalog.length?"No matching tags.":"Create your first tag.";
      list.scrollTop=scroll;
      if(assign)active("apply").disabled=active("discard").disabled=!staged.size;
      else active("clear").disabled=!filterActive()&&matchMode==="any";
      panel.querySelector(".bm-count").textContent=assign?
        (staged.size?staged.size+" pending changes":"Changes apply only to this selection."):
        filterActive()?visible.filter(highlighted).length+" of "+visible.length+" nodes highlighted":
        matchMode==="missing"?"Select tags to exclude.":visible.length+" nodes on the map";
    }
    search.oninput=()=>{tagSearch=search.value;rows();};
    rows();
    if(creating){
      const input=panel.querySelector(".bm-confirm input");
      input.oninput=()=>{
        const duplicate=catalog.some(t=>keyOf(t)===keyOf(input.value));
        active("create").disabled=!cleanTag(input.value)||duplicate;
        panel.querySelector(".bm-confirm p").textContent=duplicate?"This tag already exists.":"";
      };
      input.onkeydown=e=>{if(e.key==="Enter"){e.preventDefault();active("create").click();}};
      input.focus();
    }
    if(deleting)active("delete").focus();
  }
  function openTags(mode){
    tagMode=mode;tagSearch="";creating=false;deleting="";staged.clear();
    page="tags";panel.hidden=false;panel.classList.remove("wide");panel.scrollTop=0;
    tagPanel();
    panel.querySelector("input[type=search]").focus({preventScroll:true});
  }
  async function tagAction(action,index){
    if(busy)return;
    if(action==="close"){if(abandon()){show();$('[data-act="tags"]').focus();}return;}
    if(action==="assign"||action==="filter"){if(action!==tagMode&&abandon())openTags(action);return;}
    if(action==="clear"){tagFilters.clear();matchMode="any";draw();}
    if(action==="discard")staged.clear();
    if(action==="new"||action==="cancel"||index!==undefined){
      creating=action==="new";deleting=index===undefined?"":catalog[index];
    }
    if(["apply","create","delete"].includes(action)){
      const controls=panel.querySelectorAll("input,button,select");
      controls.forEach(c=>c.disabled=true);
      try {
        if(action==="apply"){
          const changed=flag=>[...staged].filter(([,v])=>v===flag).map(([t])=>t);
          await save("tag_apply",{ids:targetIds(),add:changed(true),remove:changed(false)});
          staged.clear();showToast("Tags updated");
        }else if(action==="create"){
          const name=cleanTag(panel.querySelector(".bm-confirm input").value);
          await save("tag_create",{title:name});
          if(tagMode==="assign")staged.set(name,true);
          creating=false;tagSearch="";
        }else{
          await save("tag_delete",{title:deleting});
          staged.delete(deleting);tagFilters.delete(deleting);deleting="";draw();
        }
      }catch(err){
        controls.forEach(c=>c.disabled=false);
        panel.querySelector(".bm-error").textContent=err.message;
        return;
      }
    }
    tagPanel();
  }
  const branchView=label==="YT";
  let focusId=initial.root;
  function layoutBranch(id){
    const center=nodes.get(id);
    focusId=id;
    for(const n of nodes.values()) n.offscreen=true;
    center.offscreen=false;
    center.x=0;center.y=0;
    const children=center.children.filter(n=>!n.hidden);
    const split=Math.ceil(children.length/2);
    for(const [side,list] of [[-1,children.slice(0,split)],[1,children.slice(split)]]){
      list.forEach((n,i)=>{
        n.offscreen=false;
        n.x=n.layout?.x??side*306;
        n.y=n.layout?.y??(i-(list.length-1)/2)*105;
      });
    }
    autoFit=true;
  }
  function rebuild() {
    nodes = new Map([...doc.categories,...doc.concepts].map(n=>[n.id,{...n,children:[]}]));
    for (const n of nodes.values()) {
      n.parent=nodes.get(n.map_parent || n.parent_id || n.category_id);
      n.parent?.children.push(n);
    }
    function hideBranch(n,hidden) {
      n.hidden=hidden || Boolean(n.archived);
      n.children.forEach(child=>hideBranch(child,n.hidden));
    }
    hideBranch(nodes.get(doc.root),false);
    indexTags();
    let row=0;
    function layout(n,level) {
      for(const child of n.children) layout(child,level+1);
      const ys=n.children.map(c=>c.base);
      n.base=ys.length ? (ys[0]+ys.at(-1))/2 : row++ * 174;
      n.x=n.layout?.x ?? level*305;
      n.y=n.layout?.y ?? n.base;
    }
    layout(nodes.get(doc.root),0);
    // Preserve the left/right branches and relative positions of imported maps.
    if(branchView){
      layoutBranch(nodes.get(focusId)?.hidden?doc.root:focusId);
    } else if(label!=="Branding") {
      const placed=[];
      for(const n of nodes.values()){
        if(!n.layout && !n.map_parent && (n.position || n.id===doc.root)){
          const pos=n.position || {x:650,y:440};
          n.x=(pos.x-650)*.66;
          n.y=(pos.y-440)*.72;
        }
        if(n.layout || n.position && !n.map_parent || n.id===doc.root) placed.push(n);
      }
      for(const n of nodes.values()){
        if(placed.includes(n)) continue;
        n.x=n.parent.x+(n.parent.x<0?-305:305);
        n.y=n.parent.y;
        while(placed.some(p=>Math.abs(p.x-n.x)<248 && Math.abs(p.y-n.y)<106)) n.y+=130;
        placed.push(n);
      }
    }
    selected=nodes.get(current);
  }
  function transform() {
    world.style.transform=`translate(${tx}px,${ty}px) scale(${zoom})`;
    $('[data-act="reset"]').textContent=Math.round(zoom*100)+"%";
  }
  // Map-space offsets keep the badge attached through pan, zoom and node moves.
  const archiveOffset=n=>n.archive_offset ?? {x:88,y:-66};
  function fit() {
    if (!canvas.clientWidth) return;
    autoFit=true;
    const visible=[...nodes.values()].filter(n=>!n.hidden&&!n.offscreen);
    const xs=visible.map(n=>n.x), ys=visible.map(n=>n.y);
    for(const n of visible) if(n.children.some(c=>c.archived)){
      const offset=archiveOffset(n);
      xs.push(n.x+offset.x);ys.push(n.y+offset.y);
    }
    const x=Math.min(...xs),y=Math.min(...ys), w=Math.max(...xs)-x,h=Math.max(...ys)-y;
    zoom=Math.max(.1,Math.min(1.25,(canvas.clientWidth-42)/(w+246),(canvas.clientHeight-105)/(h+82)));
    tx=(canvas.clientWidth-w*zoom)/2-x*zoom;
    ty=(canvas.clientHeight-h*zoom)/2-y*zoom;
    transform();
  }
  function scale(value,x=canvas.clientWidth/2,y=canvas.clientHeight/2) {
    autoFit=false;
    value=Math.max(.15,Math.min(2.6,value));
    tx=x-(x-tx)*value/zoom; ty=y-(y-ty)*value/zoom; zoom=value;
    transform();
  }
  const belongs = item => (item.category || "General")===label ||
    (doc.mergedGeneral && item.category==="General (Data)");
  function unlinkedNotes() {
    const space = new Set(), data = new Set();
    for (const n of nodes.values()) {
      for (const id of n.space_note_ids || []) space.add(id);
      if (n.primary_note_id) data.add(n.primary_note_id);
      for (const id of n.linked_note_ids || []) data.add(id);
    }
    return [
      ...state.notes.filter(n=>belongs(n) && !space.has(n.id))
        .map(n=>({...n,native:n,comment:n.content})),
      ...doc.items.filter(n=>n.type==="note" && nodes.has(n.category_id) && !data.has(n.id))
    ];
  }
  function draw() {
    const countUnlinked = unlinkedNotes().length;
    $(".bm-unlinked").hidden = !countUnlinked;
    $('[data-act="unlinked"]').innerHTML = icon("note")+" Unlinked notes <strong>"+countUnlinked+"</strong> ›";
    let lines="", cards="";
    for (const n of nodes.values()) {
      if(n.hidden||n.offscreen) continue;
      const p=n.id===focusId?null:n.parent, mid=p && (n.x+p.x)/2;
      const [tone,tint]=category(n)?["#b5a0e0","#f5efff"]:n.children.length?["#6cb99e","#e2f6ec"]:["#e6ac6e","#fff4df"];
      if(p) lines+=`<path stroke="${tone}" stroke-width="3" d="M${p.x} ${p.y} C${mid} ${p.y},${mid} ${n.y},${n.x} ${n.y}"/>`;
      const count=n.children.filter(child=>child.archived).length;
      if(count){
        const {x,y}=archiveOffset(n);
        const edge=Math.max(1,Math.abs(x)/112,Math.abs(y)/32);
        lines+=`<path stroke="#c9976b" stroke-width="1.5" d="M${n.x+x/edge} ${n.y+y/edge} L${n.x+x} ${n.y+y}"/>`;
        const hint=esc(title(n))+": "+count+" archived · Click to view or drag to move";
        cards+=`<button class="bm-archive" data-owner="${esc(n.id)}" title="${hint}" aria-label="${hint}" style="left:${n.x+x}px;top:${n.y+y}px">${icon("archive")}<span>${count}</span></button>`;
      }
      const tags=tagsByNode.get(n.id);
      const match=p&&filterActive()?(highlighted(n)?"bm-hit":"bm-fade"):"";
      cards+=`<button class="bm-node ${match} ${p?'':'root'}" aria-pressed="${picked.size?picked.has(n.id):current===n.id}" data-id="${esc(n.id)}" title="${esc(title(n))}" style="left:${n.x}px;top:${n.y}px;--tone:${tone};--tint:${tint}">${icon(nodeIcon(n))}<span>${esc(title(n))}</span>${tags.length?`<small class="bm-node-tags">${badge(tags[0])}${tags.length>1?" +"+(tags.length-1):""}</small>`:""}</button>`;
      if(branchView && p && n.children.some(c=>!c.hidden)){
        cards+=`<button class="bm-branch" data-branch="${esc(n.id)}" style="left:${n.x-112}px;top:${n.y}px" title="Open branch" aria-label="Open ${esc(title(n))} branch">${n.children.filter(c=>!c.hidden).length} ›</button>`;
      }
      cards+=`<button class="bm-add" data-add="${esc(n.id)}" aria-label="Add child to ${esc(title(n))}" title="Add concept or subcategory" style="left:${n.x+112}px;top:${n.y}px">${icon("plus")}</button>`;
    }
    world.innerHTML='<svg aria-hidden="true">'+lines+'</svg>'+cards;
    if(branchView){
      const up=nodes.get(focusId).parent;
      let button=$("[data-up]");
      if(!button){
        button=document.createElement("button");button.dataset.up="";
        $(".bm-tools").prepend(button);
      }
      button.hidden=!up;
      button.textContent="← Back";
    }
    const tagButton=$('[data-act="tags"]');
    tagButton.setAttribute("aria-pressed",String(filterActive()||page==="tags"));
    tagButton.innerHTML=icon("tag")+" Tags"+(filterActive()?" · "+(matchMode==="empty"?"Untagged":tagFilters.size):"");
    const archived=[...nodes.values()].filter(n=>n.archived);
    $('[data-act="archived"]').innerHTML=icon("archive")+" Archive ("+archived.length+")";
    $(".bm-tag").textContent=picked.size ? picked.size+" selected · Right-click for actions" : "Drag to select · Space + drag to pan";
    if (el.isConnected) {
      const path=[];
      for(let n=selected;n;n=n.parent) path.unshift(n);
      const heading=document.getElementById("view-title");
      heading.replaceChildren();
      for(const n of path) {
        const b=document.createElement("button");
        b.textContent=title(n); b.onclick=()=>select(n.id);
        if(heading.childNodes.length) heading.append(" / ");
        heading.append(b);
      }
    }
  }
  const noteName = n => n.title || doc.concepts.find(c=>c.primary_note_id===n.id)?.title || n.comment?.trim().slice(0,80) || "Untitled";
  function noteTasks(note) {
    return (note.note_tasks || []).map(task=>({...task, noteId:note.id,
      category_id:note.category_id, localTask:true, completed:task.done}));
  }
  function content() {
    const scope=new Set(), refs=new Set(), spaceRefs=new Set();
    function visit(n) {
      scope.add(n.id);
      for(const id of n.space_note_ids || []) spaceRefs.add(id);
      for (const id of [n.primary_note_id,...(n.linked_note_ids||[])]) if(id) refs.add(id);
      n.children.forEach(visit);
    }
    visit(selected);
    const notes=doc.items.filter(n=>n.type==="note" && (scope.has(n.category_id)||refs.has(n.id)));
    const links=doc.links.filter(l=>scope.has(l.node));
    // Match category links to note references one-to-one. Keep repeated URLs
    // and preserve attachment and comment metadata even in a single note.
    const pools=new Map();
    const linkKey=l=>JSON.stringify([l.title,l.url]);
    for(const c of doc.categories)for(const link of c.links||[]){
      const key=linkKey(link);
      if(!pools.has(key))pools.set(key,[]);
      pools.get(key).push(link);
      if(scope.has(c.id) || notes.some(n=>n.id===link.map_note_id))links.push(link);
    }
    for(const n of doc.items)for(const ref of n.links||[]){
      const full=pools.get(linkKey(ref))?.shift()||ref;
      if(notes.includes(n)&&!links.includes(full))links.push(full);
    }
    for(const n of state.notes.filter(n=>spaceRefs.has(n.id) || (current===doc.root && belongs(n))))
      notes.push({...n,native:n,comment:n.content});
    const all=state.reminders.filter(t=>belongs(t) && scope.has(doc.bindings[t.id] || doc.root))
      .sort((a,b)=>Number(a.completed)-Number(b.completed)||a.dateTimeMillis-b.dateTimeMillis);
    const localTasks=doc.items.filter(n=>n.type==="task" && scope.has(n.category_id))
      .map(n=>({...n,localTask:true,completed:n.done}))
      .concat(notes.filter(n=>!n.native).flatMap(noteTasks));
    const tasks=[...all.filter(t=>t.type==="TASK"),...localTasks]
      .sort((a,b)=>Number(a.completed)-Number(b.completed));
    return {notes,links,tasks,reminders:all.filter(t=>t.type==="REMINDER")};
  }
  const labels={notes:"Notes",links:"Links",tasks:"Tasks",reminders:"Reminders"};
  function record(type,n,i) {
    let info="",symbol=icon({notes:"note",links:"link",tasks:"task",reminders:"bell"}[type]);
    if(type==="notes"){
      info=n.comment?.slice(0,88);
      if(n.images?.[0]?.data_url) symbol=`<img src="${esc(n.images[0].data_url)}" alt="">`;
    }else if(type==="links"){
      if(!/^https?:\/\//i.test(n.url)) return "";
      if(n.comments||n.images?.length)return `<button class="bm-record" data-record="links" data-index="${i}">${symbol}<span>${esc(n.title)}<small>${esc(n.url)} · View details</small></span>›</button>`;
      return `<a class="bm-record" href="${esc(n.url)}" target="_blank" rel="noopener noreferrer">${symbol}<span>${esc(n.title)}<small>${esc(n.url)}</small></span>↗</a>`;
    }else{
      info=n.localTask?(n.completed?"Completed · Local":"No due date · Local"):(n.completed?"Completed · ":n.dateTimeMillis<Date.now()?"Overdue · ":"")+new Date(n.dateTimeMillis).toLocaleString("en-US",{month:"short",day:"numeric",hour:"numeric",minute:"2-digit"});
    }
    return `<button class="bm-record" data-record="${type}" data-index="${i}">${symbol}<span>${esc(type==="notes"?noteName(n):n.title)}<small>${esc(info)}</small></span></button>`;
  }
  function agenda(type,rows) {
    const pending=rows.filter(n=>!n.completed);
    return `<section class="bm-section"><div class="bm-line"><h3>Upcoming ${type}</h3>${btn("add-"+type,"New "+type.slice(0,-1),"plus")}</div>
      ${pending.slice(0,3).map((n,i)=>record(type,n,i)).join("")||`<p class="bm-muted">No pending ${type}.</p>`}
      <button class="bm-text" data-act="${type}">View all ${type} (${rows.length}) →</button></section>`;
  }
  function show(next="summary", item=null) {
    if(page==="tags"){staged.clear();$('[data-act="tags"]').setAttribute("aria-pressed",String(filterActive()));}
    page=next; detail=item; panel.hidden=false; panel.scrollTop=0;
    panel.classList.toggle("wide",page!=="summary");
    const data=content();
    const intro=`<div class="bm-line"><span class="bm-kicker">${current===doc.root?"Category":category(selected)?"Subcategory":"Concept"}</span>${btn("panel","Close details","close")}</div>
      <div class="bm-heading">${icon(nodeIcon(selected))}${esc(title(selected))}</div>
      ${tagsByNode.get(current).map(t=>`<button data-act="tag" title="Manage tags">${badge(t)}</button>`).join("")}`;
    const back=`<button class="bm-text" data-act="back">← ${["view","note"].includes(page)?"Notes":page==="task"?"Tasks":["link","linkView"].includes(page)?"Links":"Details"}</button>`;
    if(page==="summary") {
      panel.innerHTML=intro+`<div class="bm-access">
        <button data-act="notes">${icon("note")} Notes <small>${data.notes.length}</small> ›</button>
        <button data-act="links">${icon("link")} Links <small>${data.links.length}</small> ›</button></div>
        ${agenda("tasks",data.tasks)}${agenda("reminders",data.reminders)}
        <p class="bm-muted">${selected.children.length?"Includes child nodes. ":""}The map and imported data are saved on this PC.</p>`;
    } else if(page==="unlinked") {
      const pending=unlinkedNotes();
      const concepts=mapTargets().filter(n=>!category(n));
      panel.innerHTML=intro+back+'<h3>Unlinked notes ('+pending.length+')</h3>'+
        (pending.length ? '<p class="bm-muted">Create a child under the selected node or link a note to an existing concept. The original note stays in place.</p>'+
        '<label>Destination<select data-destination><option value="">New node under '+esc(title(selected))+'</option>'+
        concepts.map(n=>'<option value="'+esc(n.id)+'">Link to '+esc(title(n))+'</option>').join("")+'</select></label>'+
        pending.map(n=>`<div class="bm-pending" data-source="${n.native?"space":"data"}" data-note="${esc(n.id)}">
          <button class="bm-record" data-act="preview-note">${icon("note")}<span>${esc(noteName(n))}<small>${esc(n.comment?.slice(0,110)||"")}</small></span></button>
          <button class="bm-save" data-act="link-note">Add to map</button></div>`).join("")
        : '<p class="bm-muted">All notes are linked.</p>');
    } else if(page==="archived") {
      const owner=nodes.get(item);
      const entries=(owner?owner.children:[...nodes.values()]).filter(n=>n.archived);
      panel.innerHTML=back+'<h3>Archived branches</h3>'+
        (owner?`<p class="bm-muted">From ${esc(title(owner))}</p>`:"")+
        (entries.map(n=>`<button class="bm-record" data-restore="${esc(n.id)}"><span>${esc(title(n))}</span>Restore</button>`).join("")||'<p class="bm-muted">Nothing archived.</p>')+
        (owner?'<button class="bm-text" data-act="archived">View all archived branches →</button>':"");
    } else if(labels[page] || page==="search") {
      const list=page==="search"?Object.keys(labels):[page];
      panel.innerHTML=intro+back+`<div class="bm-line"><h3>${labels[page]||"Search results"}</h3>${labels[page]?btn("add-"+page,"Add "+page.slice(0,-1),"plus"):""}</div>
        <input aria-label="Filter results" placeholder="Filter results…" type="search"><div data-results></div>`;
      const input=panel.querySelector("input");
      input.value=page==="search"?query:"";
      input.oninput=()=>{
        const q=input.value.toLowerCase().trim();
        const matches=n=>[n.name,n.title,n.comment,n.comments,n.description,n.url,...(n.tags||[])].some(v=>v?.toLowerCase().includes(q));
        const hits=page==="search"?[...nodes.values()].filter(n=>!n.hidden&&matches(n)).map(n=>`<button class="bm-record" data-id="${esc(n.id)}">${icon(nodeIcon(n))}${esc(title(n))}</button>`).join(""):"";
        $("[data-results]").innerHTML=hits+list.map(k=>data[k].map((n,i)=>!q||matches(n)?record(k,n,i):"").join("")).join("")||'<p class="bm-muted">No results.</p>';
      };
      input.oninput();
    } else if(page==="task"){
      panel.innerHTML=intro+back+`<form><h3>Edit task</h3>
        <p class="bm-muted">Imported from Clusiv Data · Stored on this PC</p>
        ${item.noteId ? `<button type="button" class="bm-text" data-act="parent-note">Note · ${esc(noteName(doc.items.find(n=>n.id===item.noteId)))}</button>` : ""}
        <label>Title<textarea name="title" required maxlength="10000">${esc(item.title)}</textarea></label>
        <label>Description<textarea name="comment">${esc(item.comment)}</textarea></label>
        <label>Status<select name="done"><option value="no">Pending</option><option value="yes" ${item.done?"selected":""}>Completed</option></select></label>
        <div class="bm-line"><button type="button" data-act="back">Cancel</button><button class="bm-save">Save</button></div></form>`;
    } else if(page==="linkView") {
      panel.innerHTML=back+`<h3>${esc(item.title)}</h3>
        <a class="bm-record" href="${esc(item.url)}" target="_blank" rel="noopener noreferrer">Open link ↗</a>
        <div class="bm-note">${esc(item.comments)}</div>
        ${item.images.map((img,i)=>`<button class="bm-image" data-image="${i}"><img alt="Open attachment ${i+1}" src="${esc(img.data_url)}"></button>`).join("")}`;
    } else if(page==="view") {
      panel.innerHTML=back+`<div class="bm-line"><h3>${esc(noteName(item))}</h3>${btn("edit-note","Edit note","edit")}</div>
        ${doc.__SYSTEM_GLOBAL_FLOW_LINKED_NOTE_IDS__?.includes(item.id)?'<p class="bm-muted">Linked in Clusiv Data · Flows</p>':""}
        ${doc.__SYSTEM_GLOBAL_QUICK_TEXT_LINKED_NOTE_IDS__?.includes(item.id)?'<p class="bm-muted">Linked in Clusiv Data · Quick Texts</p>':""}
        ${item.note_tasks?.length ? '<h3>Tasks</h3>'+noteTasks(item).map((task,i)=>`<button class="bm-record" data-act="note-task" data-index="${i}">${icon("task")}<span>${esc(task.title)}<small>${task.done?"Completed":"Pending"}</small></span></button>`).join("") : ""}
        ${(item.tags||[]).map(badge).join("")}<div class="bm-note">${esc(item.comment)}</div>${item.images.map((img,i)=>`<button class="bm-image" data-image="${i}"><img alt="Open attachment ${i+1}" src="${esc(img.data_url)}"></button>`).join("")}`;
    } else {
      panel.innerHTML=intro+back+`<form><h3>${page==="group"?"Create group":page==="child"?"Add child":page==="rename"?"Rename":page==="link"?"New link":item?"Edit note":"New note"}</h3>
        ${page==="child"?'<label>Type<select name="kind"><option value="concept">Concept</option><option value="category">Subcategory</option></select></label>':""}
        <label>${page==="group"?"Group name":"Title"}<input required maxlength="200" name="title" value="${esc(page==="rename"?title(selected):item?.title||"")}"></label>
        ${page==="note"?`<label>Content<textarea name="comment">${esc(item?.comment)}</textarea></label>`:""}
        ${page==="link"?'<label>URL<input type="url" name="url" required placeholder="https://"></label>':""}
        <div class="bm-line"><button type="button" data-act="back">Cancel</button><button class="bm-save">Save</button></div></form>`;
      panel.querySelector("input").focus();
    }
  }
  function abandon() {
    return !busy && (!panel.querySelector("form") && !(page==="tags" && staged.size) || confirm("Discard unsaved changes?"));
  }
  function select(id) {
    if(!abandon()) return false;
    picked.clear();current=id; selected=nodes.get(id);
    if(branchView){
      layoutBranch(!selected.parent || selected.children.some(c=>!c.hidden)?id:selected.parent.id);
      fit();
    }
    draw(); show();
    return true;
  }
  async function save(action,fields={}) {
    if(busy) throw Error("Another change is being saved.");
    busy=true;
    try {
      const updated=await api({action,node:current,revision:doc.revision,...fields});
      if(disposed) return;
      if(!updated) throw Error("Workspace unavailable.");
      doc=updated;
      host.publishNotes?.(doc);
      if(action==="archive" || action==="group"){
        current=action==="group"?doc.concepts.at(-1).id:doc.root;
        picked.clear();
      }
      if(branchView && ["child","group","archive"].includes(action)) focusId=current;
      rebuild(); draw();
      if(["child","group","restore","archive"].includes(action)) fit();
    } finally {busy=false;}
  }
  function fail(e) {showToast(e.message,"error");}
  el.onsubmit=async e=>{
    e.preventDefault();
    if(busy) return;
    const form=e.target, fields=Object.fromEntries(new FormData(form));
    if(page==="group") fields.ids=detail;
    else if(detail) fields.id=detail.id;
    if(page==="task") {
      fields.done=fields.done==="yes";
      if(detail.noteId) fields.noteId=detail.noteId;
    }
    const next=page==="task"?"tasks":page==="note"?"notes":page==="link"?"links":"summary";
    const button=form.querySelector(".bm-save");
    button.disabled=true;
    try {await save(page,fields);show(next);}
    catch(err){fail(err);}
    finally {button.disabled=false;}
  };
  el.onclick=async e=>{
    const b=e.target.closest("button");
    if(!b || b.type==="submit" && b.form && !b.dataset.act) return;
    const {act,id,image,record:kind,index}=b.dataset;
    if(act==="note-task") return show("task",noteTasks(detail)[index]);
    if(act==="parent-note") {
      if(abandon()) show("view",doc.items.find(n=>n.id===detail.noteId));
      return;
    }
    if(act==="unlinked") {
      if(abandon()) show("unlinked");
      return;
    }
    if(act==="preview-note" || act==="link-note") {
      const {source,note}=b.closest("[data-note]").dataset;
      const item=unlinkedNotes().find(n=>n.id===note && Boolean(n.native)===(source==="space"));
      if(!item) return show("unlinked");
      if(act==="preview-note") {
        if(!item.native) return show("view",item);
        if(document.fullscreenElement===el) await document.exitFullscreen();
        return host.openNoteDrawer(item.native);
      }
      const destination=$("[data-destination]").value;
      try {
        await save("link_note",{node:destination||current,source,id:note,create:!destination,
          title:noteName(item).trim().slice(0,300)||"Untitled"});
        picked.clear();
        current=destination||doc.concepts.at(-1).id;
        selected=nodes.get(current);
        if(branchView) layoutBranch(selected.parent.id);
        draw(); fit(); show("notes");
        showToast("Note linked to "+title(selected));
      } catch(err) { fail(err); }
      return;
    }
    if(b.closest(".bm-tags"))return tagAction(b.dataset.tagAction,b.dataset.removeTag);
    if(b.dataset.up!==undefined)return select(nodes.get(focusId).parent.id);
    if(b.dataset.branch)return select(b.dataset.branch);
    if(b.dataset.add) {
      if(!abandon()) return;
      picked.clear();current=b.dataset.add;selected=nodes.get(current);
      draw();show("child");return;
    }
    if(b.dataset.owner){
      if(!abandon())return;
      picked.clear();current=b.dataset.owner;selected=nodes.get(current);
      draw();show("archived",current);return;
    }
    if(b.dataset.restore) {
      const owner=detail;
      try {await save("restore",{ids:[b.dataset.restore]});show("archived",owner);}
      catch(err){fail(err);}
      return;
    }
    if(id && (e.ctrlKey || e.metaKey || e.shiftKey) && world.contains(b)){
      if(id===doc.root || !abandon())return;
      if(picked.has(id)) picked.delete(id);
      else {
        if(!picked.size && current!==doc.root && current!==id) picked.add(current);
        picked.add(id);
      }
      finishSelection();return;
    }
    if(id) return select(id);
    if(image!=null) {
      $("dialog img").src=detail.images[image].data_url;
      $("dialog").showModal();return;
    }
    if(kind){
      const item=content()[kind][index];
      if(!item) return;
      if(document.fullscreenElement===el) await document.exitFullscreen();
      if(kind==="notes") return item.native?host.openNoteDrawer(item.native):show("view",item);
      if(kind==="links")return show("linkView",item);
      if(item.localTask)return show("task",item);
      return host.openReminderDrawer(item);
    }
    if(act==="dismiss") return $("dialog").close();
    if(act==="fit") return fit();
    if(act==="reset") return scale(1);
    if(act==="in"||act==="out") return scale(zoom*(act==="in"?1.2:1/1.2));

    if(act==="full") return document.fullscreenElement?document.exitFullscreen():el.requestFullscreen();
    if(act==="panel"){panel.hidden=!panel.hidden;return;}
    if(act==="back") return show(page==="linkView"?"links":page==="task"?"tasks":["note","view"].includes(page)?"notes":page==="link"?"links":"summary");
    if(act==="edit-note") return show("note",detail);
    if(!abandon()) return;
    if(act==="add-notes") return show("note");
    if(act==="add-links") return show("link");
    if(act==="add-tasks"||act==="add-reminders"){
      if(document.fullscreenElement===el) await document.exitFullscreen();
      return host.create(act==="add-tasks"?"TASK":"REMINDER",current);
    }
    if(act==="archive"){
      try {await save("archive",{ids:targetIds()});show();showToast("Archived. Click the parent's archive icon to restore.");}
      catch(err){fail(err);}
      return;
    }
    if(act==="tags" || act==="tag"){
      openTags(act==="tags"?"filter":"assign");
      $('[data-act="tags"]').setAttribute("aria-pressed","true");
      return;
    }
    if(act==="group") return show(act,targetIds());
    if(labels[act] || act==="archived" || act==="rename") show(act);
  };
  const box=$(".bm-selection"), menu=$(".bm-context");
  const targetIds=()=>picked.size?[...picked]:current===doc.root?[]:[current];
  function finishSelection(){
    current=[...picked].at(-1)||doc.root;
    selected=nodes.get(current);
    draw();show();
  }
  function closeMenu(){menu.hidden=true;}
  function outside(e){if(!menu.contains(e.target))closeMenu();}
  document.addEventListener("pointerdown",outside,true);
  menu.onclick=closeMenu;
  canvas.oncontextmenu=e=>{
    if(e.target.closest(".bm-bar"))return;
    e.preventDefault();
    if(busy||drag)return;
    const id=e.target.closest("[data-id]")?.dataset.id;
    if(!id&&!picked.size)return closeMenu();
    if(!abandon())return;
    const rect=canvas.getBoundingClientRect();
    if(id&&!picked.has(id)){
      picked.clear();current=id;selected=nodes.get(id);draw();show();
    } else if($("form")) show();
    const count=targetIds().length;
    const option=(action,text)=>`<button role="menuitem" data-act="${action}">${icon({rename:"edit",group:"plane",archive:"archive",tag:"tag"}[action])}${text}</button>`;
    menu.innerHTML=(count<=1?option("rename","Rename"):"")+(count?
      option("archive",count===1?"Archive note":"Archive "+count+" notes")+
      option("tag","Tag selection ("+count+")")+option("group","Create group ("+count+")"):"");
    menu.hidden=false;
    menu.style.left=Math.max(0,Math.min(e.clientX-rect.left,canvas.clientWidth-menu.offsetWidth-6))+"px";
    menu.style.top=Math.max(0,Math.min(e.clientY-rect.top,canvas.clientHeight-menu.offsetHeight-6))+"px";
    menu.querySelector("button").focus({preventScroll:true});
  };
  function keydown(e){
    if(el.isConnected&&e.key==="Escape"&&page==="tags"&&!panel.hidden&&!state.drawer?.open){
      e.preventDefault();if(abandon())show();return;
    }
    if(!el.isConnected||e.target.closest("input,textarea,select,dialog")||state.drawer?.open)return;
    if(e.code==="Space"&&!e.altKey&&!e.metaKey && !e.target.closest("button")){
      spaceHeld=true;e.preventDefault();
    }
    if(e.key==="Escape"){
      closeMenu();
      if(drag) cancelDrag();
      else if(picked.size){picked.clear();draw();}
    }
  }
  function keyup(e){if(e.code==="Space")spaceHeld=false;}
  function blur(){spaceHeld=false;closeMenu();if(drag)cancelDrag();}
  window.addEventListener("keydown",keydown);
  window.addEventListener("keyup",keyup);
  window.addEventListener("blur",blur);
  canvas.onwheel=e=>{
    if(e.altKey||e.metaKey)return;
    e.preventDefault();
    if(drag)return;
    closeMenu();
    const r=canvas.getBoundingClientRect();
    const unit=size=>e.deltaMode===2?size:e.deltaMode===1?16:1;
    const dy=e.deltaY*unit(r.height);
    // Chromium sends pinch as Ctrl + wheel. Match Data's bounded exponential curve.
    if(e.ctrlKey){
      const exponent=-Math.sign(dy)*Math.min(.384,Math.abs(dy)*.01,.08+Math.abs(dy)*.001);
      scale(zoom*Math.exp(exponent),e.clientX-r.left,e.clientY-r.top);
    }else{
      autoFit=false;tx-=e.deltaX*unit(r.width);ty-=dy;transform();
    }
  };
  canvas.onpointerdown=e=>{
    if(e.target.closest(".bm-bar,.bm-context,.bm-add,.bm-branch")||drag||busy||!e.isPrimary||e.button>1)return;
    const owner=e.target.closest("[data-owner]")?.dataset.owner;
    const id=owner||e.target.closest("[data-id]")?.dataset.id;
    const pan=spaceHeld||e.button===1||(!id&&e.pointerType==="touch");
    const multi=e.ctrlKey||e.metaKey||e.shiftKey;
    if(!pan&&!id&&!abandon())return;
    const mode=pan?"pan":owner?"archive":id?"nodes":"select";
    const ids=picked.has(id)?[...picked]:[id];
    const start=mode==="nodes"?ids.map(key=>{const n=nodes.get(key);return {key,x:n.x,y:n.y};}):[];
    drag={pointer:e.pointerId,mode,id,x:e.clientX,y:e.clientY,left:tx,top:ty,start,
      offset:owner?archiveOffset(nodes.get(owner)):null,base:multi?[...picked]:[],before:[...picked]};
    canvas.focus({preventScroll:true});
    if(!id||pan)canvas.setPointerCapture(e.pointerId);
  };
  canvas.onpointermove=e=>{
    if(!drag||drag.pointer!==e.pointerId)return;
    const dx=e.clientX-drag.x,dy=e.clientY-drag.y;
    if(!drag.active&&Math.hypot(dx,dy)<4)return;
    if(!drag.active)canvas.setPointerCapture(e.pointerId);
    drag.active=true;
    if(drag.mode==="select"){
      const r=canvas.getBoundingClientRect();
      const left=Math.min(e.clientX,drag.x),top=Math.min(e.clientY,drag.y);
      box.hidden=false;
      Object.assign(box.style,{left:left-r.left+"px",top:top-r.top+"px",width:Math.abs(dx)+"px",height:Math.abs(dy)+"px"});
      picked.clear();drag.base.forEach(id=>picked.add(id));
      for(const card of world.querySelectorAll(".bm-node:not(.root)")){
        const bounds=card.getBoundingClientRect();
        if(bounds.left<=left+Math.abs(dx)&&bounds.right>=left&&bounds.top<=top+Math.abs(dy)&&bounds.bottom>=top)
          picked.add(card.dataset.id);
        card.setAttribute("aria-pressed",String(picked.has(card.dataset.id)));
      }
      return;
    }
    autoFit=false;
    if(drag.mode==="pan"){tx=drag.left+dx;ty=drag.top+dy;transform();return;}
    if(drag.mode==="archive"){
      nodes.get(drag.id).archive_offset={x:drag.offset.x+dx/zoom,y:drag.offset.y+dy/zoom};
      draw();return;
    }
    for(const {key,x,y} of drag.start){
      const n=nodes.get(key);n.x=x+dx/zoom;n.y=y+dy/zoom;
    }
    draw();
  };
  function cancelDrag(){
    if(!drag)return;
    picked.clear();drag.before.forEach(id=>picked.add(id));
    drag=null;box.hidden=true;rebuild();draw();
  }
  canvas.onpointercancel=cancelDrag;
  canvas.onlostpointercapture=e=>{if(drag?.pointer===e.pointerId)cancelDrag();};
  canvas.onpointerup=async e=>{
    if(!drag||drag.pointer!==e.pointerId)return;
    const end=drag;drag=null;box.hidden=true;
    if(end.active&&end.mode==="archive"){
      const {x,y}=archiveOffset(nodes.get(end.id));
      if(Math.abs(x)<134&&Math.abs(y)<52){rebuild();draw();return;}
      try {await save("move_archive",{node:end.id,x,y});}
      catch(err){rebuild();draw();fail(err);}
      return;
    }
    if(end.mode==="select"){
      if(!end.active){picked.clear();end.base.forEach(id=>picked.add(id));}
      finishSelection();return;
    }
    if(!end.active||end.mode!=="nodes")return;
    const ids=end.start.map(p=>p.key);
    const positions=Object.fromEntries(ids.map(id=>{const {x,y}=nodes.get(id);return [id,{x,y}];}));
    try {
      if(ids.length===1)await save("move",{node:end.id,...positions[end.id]});
      else await save("move_many",{ids,positions});
    }catch(err){rebuild();draw();fail(err);}
  };
  canvas.ondblclick=e=>{
    const n=nodes.get(e.target.closest("[data-id]")?.dataset.id);
    if(!n) return;
    if(branchView)return select(n.id);
    autoFit=false;zoom=1.15;
    tx=canvas.clientWidth/2-n.x*zoom;ty=canvas.clientHeight/2-n.y*zoom;transform();
  };
  const observer=new ResizeObserver(()=>{if(autoFit)fit();});
  observer.observe(canvas);
  rebuild();
  return {
    label,
    localTasks(){
      const owned = new Set(doc.categories.map(c=>c.id));
      return doc.items.filter(n=>owned.has(n.category_id))
        .flatMap(n=>n.type==="task" ? [n] : n.type==="note" ? noteTasks(n) : []);
    },
    openTask(item){
      if (!select(doc.root)) return;
      panel.hidden=false;
      show("task",item);
    },
    mount(main){
      if(!el.isConnected) main.replaceChildren(el);
      draw();
      if(page!=="tags" && !panel.querySelector("form") && query!==state.search.trim()){
        query=state.search.trim();
        if(query) {picked.clear();current=doc.root;selected=nodes.get(current);if(branchView)layoutBranch(doc.root);draw();}
        show(query?"search":"summary");
      }else if(page==="unlinked"){
        const destination=$("[data-destination]")?.value;
        const scroll=panel.scrollTop;
        show(page);panel.scrollTop=scroll;
        if(destination && $("[data-destination]")) $("[data-destination]").value=destination;
      }else if(page==="summary" || labels[page] && !panel.querySelector("input")?.value) {
        const scroll=panel.scrollTop, hidden=panel.hidden;
        show(page);panel.scrollTop=scroll;panel.hidden=hidden;
      }
      if(autoFit) fit();
    },
    home(){select(doc.root);fit();},
    async bind(node,id){await save("bind",{node,id});if(page==="summary") show();},
    destroy(){
      disposed=true;observer.disconnect();el.remove();
      document.removeEventListener("pointerdown",outside,true);
      window.removeEventListener("keydown",keydown);
      window.removeEventListener("keyup",keyup);
      window.removeEventListener("blur",blur);
    }
  };
};
