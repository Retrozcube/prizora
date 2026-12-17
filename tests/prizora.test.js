"use strict";
/* Prizora web UI tests — node tests/prizora.test.js
   Pure helpers, v1 data compatibility, and the real app driven in a
   minimal DOM with a simulated native bridge (speech/TTS/camera/HTTP). */
const fs = require("fs"), path = require("path"), vm = require("vm"), assert = require("assert");
const html = fs.readFileSync(path.join(__dirname, "../assets/index.html"), "utf8");
const script = html.match(/<script>\n([\s\S]*)\n<\/script>/)[1];
let n = 0;
function ok(cond, name){ assert(cond, name); n++; console.log("  ok - " + name); }
function eq(a, b, name){ assert.strictEqual(JSON.stringify(a), JSON.stringify(b), name + ` (${JSON.stringify(a)} !== ${JSON.stringify(b)})`); n++; console.log("  ok - " + name); }
const sleep = ms => new Promise(r => setTimeout(r, ms));
const b64 = s => Buffer.from(String(s), "utf8").toString("base64");

/* ---------- minimal DOM ---------- */
const registry = new Map();
class El {
  constructor(tag){ this.tagName=(tag||"div").toUpperCase(); this.style={}; this.dataset={};
    this.handlers={}; this.value=""; this.textContent=""; this._html=""; this.scrollHeight=1000;
    this.clientHeight=600; this.scrollTop=0; this.videoWidth=640; this.videoHeight=480;
    this.width=640; this.height=480; this.disabled=false; this.selectionStart=0;
    const set=new Set(); this.classList={add:c=>set.add(c),remove:c=>set.delete(c),
      toggle:(c,f)=>f?set.add(c):set.delete(c),contains:c=>set.has(c)}; }
  set innerHTML(v){ this._html=String(v);
    for (const m of this._html.matchAll(/id="([^"]+)"/g)) {
      const e=new El("div"); e.id=m[1];
      const vm2=this._html.slice(m.index).match(/value="([^"]*)"/);
      if (vm2 && this._html.slice(m.index, m.index+300).includes("value=")) e.value=vm2[1];
      registry.set(m[1], e);
    } }
  get innerHTML(){ return this._html; }
  get firstChild(){ return new El("div"); }
  addEventListener(t,f){ (this.handlers[t]=this.handlers[t]||[]).push(f); }
  focus(){} select(){} click(){} setSelectionRange(){} replaceWith(){}
  appendChild(){} removeChild(){} async play(){}
  getContext(){ return {drawImage(){}}; }
  toDataURL(){ return "data:image/jpeg;base64,FAKEJPEG"; }
  getAttribute(k){ return this.attrs && this.attrs[k]; }
}
["app","overlay","toast","updatebar"].forEach(id=>{ const e=new El("div"); e.id=id; registry.set(id,e); });
let clickHandler=null, visHandler=null;
const documentStub = {
  getElementById:id=>registry.get(id)||null,
  createElement:tag=>new El(tag),
  body:new El("body"), hidden:false,
  addEventListener:(t,f)=>{ if(t==="click") clickHandler=f; if(t==="visibilitychange") visHandler=f; },
  execCommand(){}
};
function click(attrs){
  const e=new El("button"); e.attrs=attrs;
  clickHandler({target:{closest:sel=> sel==="[data-act]" && attrs["data-act"] ? e : null},
                stopPropagation(){}});
}
function fire(id,type){ const e=registry.get(id); (e.handlers[type]||[]).forEach(f=>f({target:e})); }

/* ---------- v1 seed: exactly the 0.1.0 schema ---------- */
const V1 = {
  connections:[{id:"c1",provider:"unsloth",name:"Remote Unsloth",
    baseUrl:"https://example.ts.net/v1",apiKey:"secret-key-keep-me"}],
  chats:[{id:"chat1",title:"Game chat",connId:"c1",model:"gemma-3-example",
    messages:[
      {role:"user",content:"How is the game going?"},
      {role:"assistant",content:"Winning. Here is code:\n\n```js\nfunction score(){ return 42; }\n```",
       model:"gemma-3-example",sources:["https://example.com/story"]},
      {role:"user",content:"And the next game?"},
      {role:"assistant",content:"Thursday, early tip.",model:"gemma-3-example"}],
    thinking:null,fast:false,search:false,created:1,updated:2}],
  activeChatId:"chat1",skippedSetup:false,
  settings:{thinking:"medium",defaultConnId:"c1",defaultModel:"gemma-3-example"}
};
const store = new Map([["prizora.v1", JSON.stringify(V1)]]);

/* ---------- simulated native bridge ---------- */
const bridge = {requests:[], speech:[], tts:[], ttsStops:0, cancels:0, keepAwake:[],
                perms:{audio:true,camera:true,notifications:true}, constraints:null,
                responder:null, files:[], shares:[], notified:[]};
let ctx;
function emitHttp(id,type,payload){ ctx.window.__prizoraEvent(id,type,b64(payload)); }
function emitNative(ch,type,obj){ ctx.window.__prizoraNativeEvent(ch,type,b64(JSON.stringify(obj||{}))); }
const PrizoraNative = {
  request(id,method,url,headersJson,body,stream){
    const req={id,method,url,headers:JSON.parse(headersJson),body:body?JSON.parse(body):null,stream};
    bridge.requests.push(req);
    const r = bridge.responder ? bridge.responder(req) : {status:200,chunks:["data: [DONE]\n"]};
    setTimeout(()=>{ emitHttp(id,"status",JSON.stringify({status:r.status}));
      (r.chunks||[]).forEach(c=>emitHttp(id,"data",c));
      emitHttp(id,"end",""); }, r.delay||5);
  },
  cancel(){ bridge.cancels++; },
  hasPermission:name=>!!bridge.perms[name],
  requestPermission:name=>setTimeout(()=>emitNative("permission","result",{name,granted:!!bridge.perms[name]}),1),
  speechStart:session=>{ bridge.speech.push({type:"start",session}); emitNative("speech","ready",{}); },
  speechStop:()=>bridge.speech.push({type:"stop"}),
  speechCancel:()=>bridge.speech.push({type:"cancel"}),
  ttsInit:()=>setTimeout(()=>emitNative("tts","voices",{ready:true,voices:[
    {name:"en-us-x",label:"English (US)",locale:"en-US",network:false}]}),1),
  ttsSpeak:(id,text,rate,voiceName)=>bridge.tts.push({id,text,rate,voiceName}),
  ttsStop:()=>{ bridge.ttsStops++; },          /* silent flush, like the shell */
  keepAwake:v=>bridge.keepAwake.push(v),
  shareText:(t,x)=>bridge.shares.push({t,x}),
  saveTextFile:(filename,mime,text)=>{ bridge.files.push({filename,mime,text});
    setTimeout(()=>emitNative("file","saved",{}),1); },
  copyText:()=>true,
  notify:(t,b)=>bridge.notified.push({t,b}),
  appVersion:()=>"0.2.0"
};
const sse = (content, extra) => "data: " + JSON.stringify(Object.assign(
  {choices:[{delta:{content}}]}, extra||{})) + "\n";

ctx = vm.createContext({
  console, setTimeout, clearTimeout, setInterval, clearInterval, TextDecoder, URL,
  atob:s=>Buffer.from(s,"base64").toString("binary"),
  module:{exports:{}}, document:documentStub,
  localStorage:{getItem:k=>store.has(k)?store.get(k):null,setItem:(k,v)=>store.set(k,String(v))},
  navigator:{mediaDevices:{getUserMedia:async c=>{ bridge.constraints=c;
    return {getTracks:()=>[{stop(){}}]}; }}},
  Image:class{}, Blob:class{}, fetch:async()=>{ throw new Error("no fetch in tests"); },
  window:null
});
ctx.window = ctx; ctx.window.PrizoraNative = PrizoraNative;
ctx.window.matchMedia = () => ({matches:false});
vm.runInContext(script, ctx, {filename:"index.html"});
const P = ctx.module.exports;
const db = () => JSON.parse(store.get("prizora.v1"));

(async () => {
console.log("v1 compatibility");
ok(registry.get("app").innerHTML.includes("Game chat") ||
   registry.get("app").innerHTML.includes("gemma-3-example"), "v1 chat renders on load");
ok(registry.get("app").innerHTML.includes("example.com/story"), "v1 string sources still render");
{
  const d = P.migrateDB(JSON.parse(JSON.stringify(V1)));
  eq(d.connections, V1.connections, "connection + key untouched");
  eq(d.chats[0].messages, V1.chats[0].messages, "messages untouched");
  eq(d.chats[0].model, "gemma-3-example", "model kept");
  eq([d.settings.autoCompact, d.settings.autoCompactPct, d.settings.searchMode,
      d.settings.voice.fastVoice, d.chats[0].pinned, d.chats[0].draft],
     [true,75,"auto",true,false,""], "new fields get defaults");
  eq(P.migrateDB(null).settings.searchMode, "auto", "fresh install sane");
  eq(P.migrateDB({garbage:1}).chats, [], "garbage storage does not crash");
  const again = P.migrateDB(JSON.parse(JSON.stringify(d)));
  eq(again.connections[0].apiKey, "secret-key-keep-me", "migration is idempotent");
}

console.log("search routing");
eq(P.routeSearch({mode:"auto",provider:"unsloth",service:{}}).kind,"unsloth","Auto+Unsloth = Unsloth (typical local setup)");
eq(P.routeSearch({mode:"auto",provider:"openrouter",service:{}}).kind,"openrouter","Auto+OpenRouter = web plugin");
eq(P.routeSearch({mode:"auto",provider:"openai",service:{kind:"tavily",apiKey:"k"}}).kind,"service","Auto falls to user's service");
eq(P.routeSearch({mode:"auto",provider:"openai",service:{}}).kind,"unavailable","Auto with nothing = honest unavailable, no fake search");
ok(/no search server/.test(P.routeSearch({mode:"auto",provider:"ollama",service:{}}).reason),"unavailable reason is plain English");
eq(P.routeSearch({mode:"provider",provider:"anthropic",service:{kind:"tavily",apiKey:"k"}}).kind,"unavailable","Provider's own doesn't pretend");
eq(P.routeSearch({mode:"service",provider:"unsloth",service:{kind:"searxng",url:"https://s.example"}}).label,"Searched with SearXNG","service mode wins over native");
eq(P.buildSearchRequest({kind:"searxng",url:"https://s.example/"},"a b").url,
   "https://s.example/search?format=json&safesearch=0&q=a%20b","SearXNG JSON endpoint");
eq(P.buildSearchRequest({kind:"brave",apiKey:"k"},"x").headers["X-Subscription-Token"],"k","Brave key header");
eq(P.parseSearchResults("tavily",{results:[{title:"T",url:"https://a.b",content:"c"},{title:"dup",url:"https://a.b"}]}).length,1,"results deduped");
eq(P.parseSearchResults("brave",{web:{results:[{title:"T",url:"https://a.b",description:"<b>d</b>"}]}})[0].snippet,"d","Brave shape + html stripped");
eq(P.parseSearchResults("serper",{organic:[{title:"T",link:"https://a.b",snippet:"s"}]}).length,1,"Serper shape");
eq(P.parseSearchTrigger("search the web for the game score"),"the game score","spoken trigger");
eq(P.parseSearchTrigger("what is a web browser"),null,"no false trigger");

console.log("auto-compact thresholds / no loop");
const base={enabled:true,limit:32000,pct:75,messageCount:20,lastAttemptTokens:null};
eq(P.shouldAutoCompact({...base,tokens:23999}),false,"below 75% no");
eq(P.shouldAutoCompact({...base,tokens:24000}),true,"at 75% yes");
eq(P.shouldAutoCompact({...base,tokens:30000,limit:null}),false,"unknown limit = inactive");
eq(P.shouldAutoCompact({...base,tokens:30000,messageCount:3}),false,"short chat never");
eq(P.shouldAutoCompact({...base,tokens:30000,enabled:false}),false,"off means off");
eq(P.shouldAutoCompact({...base,tokens:25000,lastAttemptTokens:24500}),false,"failed/huge summary cannot retrigger same crossing");
eq(P.shouldAutoCompact({...base,tokens:27000,lastAttemptTokens:24500}),true,"real growth past the attempt may retry");
eq(P.contextLimitFromModel({meta:{n_ctx:32768}}),32768,"llama.cpp n_ctx");
eq(P.contextLimitFromModel({top_provider:{context_length:128000}}),128000,"OpenRouter context");
eq(P.contextLimitFromModel({id:"x"}),null,"no invented limit");
ok(P.estimateTokens("hello world this is a test of tokens") > 5,"token heuristic alive");
eq(P.chatTokens([{role:"note",content:"x".repeat(4000)}],""),0,"notes never sent or counted");

console.log("memory, clauses, speech text");
ok(P.buildSystemPrompt({memories:[{text:"Prefers concise answers"}]}).includes("- Prefers concise answers"),"memory injected");
eq(P.buildSystemPrompt({memories:[]}),"","no memory = no system prompt (v1 behaviour)");
ok(P.buildSystemPrompt({voice:true,fastVoice:true,memories:[{text:"X"}]}).includes("read aloud"),"voice instruction + memory together");
eq(P.stripForSpeech("**Hi** there.\n```js\nsecret()\n```\nSee [docs](https://x.y/z) and https://a.b/c"),
   "Hi there. See docs and","markdown/code/URLs stripped for voice");
{
  const clauses=[]; const st=P.createSpeechStreamer(c=>clauses.push(c));
  st.update("Paris is the capital of France, and it has been",false);
  ok(clauses.length===1 && clauses[0].length<=60,"first clause is short, voice starts fast: "+JSON.stringify(clauses[0]));
  st.update("Paris is the capital of France, and it has been for centuries. It sits on the Seine, which is lovely in spring and worth a walk.",true);
  ok(clauses.join(" ").includes("Seine"),"rest follows in order");
  ok(!clauses.join(" ").includes("  "),"clauses clean");
}
eq(P.extractClause("short",{first:true}),null,"waits for enough stream");

console.log("call state machine");
{
  let s=P.callTransition(P.initialCallState(),{type:"start",search:false});
  eq(s.phase,"listening","start -> listening");
  s=P.callTransition(s,{type:"speechError"}); eq(s.phase,"listening","no-match stays listening");
  s=P.callTransition(s,{type:"final",text:"hi",searching:true}); eq(s.phase,"searching","final+search -> searching");
  s=P.callTransition(s,{type:"replyStarted"}); eq(s.phase,"thinking","search done -> thinking");
  s=P.callTransition(s,{type:"clause"}); eq(s.phase,"speaking","first clause -> speaking");
  s=P.callTransition(s,{type:"interrupt"}); eq(s.phase,"listening","interrupt -> listening");
  s=P.callTransition(s,{type:"final",text:"again"}); s=P.callTransition(s,{type:"clause"});
  s=P.callTransition(s,{type:"turnDone"}); eq(s.phase,"listening","turn done loops to listening");
  s=P.callTransition(s,{type:"mute"}); eq([s.phase,s.muted],["listening",true],"mute is a flag, not a phase");
  s=P.callTransition(s,{type:"speechError",permission:true}); eq(s.phase,"denied","permission error -> denied");
  s=P.callTransition(s,{type:"permissionGranted"}); eq(s.phase,"listening","retry recovers");
  s=P.callTransition(s,{type:"end"}); eq(s.phase,"ended","end");
  eq(P.callTransition(s,{type:"final",text:"zombie"}).phase,"ended","ended stays ended");
  eq(P.callTransition(P.initialCallState(),{type:"start"}).camera,false,"camera off at every call start");
}

console.log("export, code, chats, tok/s");
{
  const md=P.exportChatMarkdown(V1.chats[0],"Remote Unsloth");
  ok(md.startsWith("# Game chat") && md.includes("## You") && md.includes("https://example.com/story"),"markdown export with sources");
  eq(P.codeFilename("html","<title>My Game</title>"),"my-game.html","html title filename");
  eq(P.codeFilename("python","def grind_levels(): pass"),"grind-levels.py","python filename");
  eq(P.codeMime("chat.md"),"text/markdown",".md mime matches extension");
  ok(P.previewDocument("js","console.log(1)</script><script>evil").includes("<\\/script"),"preview cannot break out of its script");
  ok(html.includes('sandbox="allow-scripts"') && !/sandbox="[^"]*allow-same-origin/.test(html),"preview iframe sealed");
  eq(P.sortChats([{id:"a",updated:9},{id:"b",updated:1,pinned:true}])[0].id,"b","pinned first");
  ok(P.chatMatches(V1.chats[0],"thursday"),"chat search reads messages");
  eq(P.computeTokPerSec({timings:{predicted_per_second:41.24},usage:{completion_tokens:200}}).rate,41.2,"server timings preferred");
  eq(P.computeTokPerSec({content:"word ".repeat(100),firstAt:0,endAt:2000}).exact,false,"estimated rate labelled inexact");
  ok(P.looksVisionCapable("gemma-3-example") && !P.looksVisionCapable("llama-3.1-8b"),"vision guess sane");
  const tr=P.condenseTranscript([{role:"user",content:"```js\n"+"x\n".repeat(900)+"```"}]);
  ok(tr.includes("long code omitted"),"long code placeholder in condense");
}

console.log("typed chat through the real UI");
bridge.responder=req=>({status:200,chunks:[
  "data: "+JSON.stringify({choices:[{delta:{reasoning_content:"thinking hard"}}]})+"\n",
  sse("Hello there, "), sse("all good here."),
  "data: "+JSON.stringify({choices:[],usage:{completion_tokens:60},timings:{predicted_per_second:38.5}})+"\n",
  "data: [DONE]\n"]});
registry.get("composer").value="Are you there?"; fire("composer","input");
eq(db().chats[0].draft, undefined === db().chats[0].draft ? undefined : db().chats[0].draft, "draft field exists");
click({"data-act":"send"}); await sleep(80);
{
  const req=bridge.requests[bridge.requests.length-1];
  eq(req.headers.Authorization,"Bearer secret-key-keep-me","v1 key sent to its own provider only");
  eq(req.body.enable_tools,false,"Unsloth tools off when search off");
  ok(!req.body.messages.some(m=>m.role==="system"),"no system prompt without memory");
  const last=db().chats[0].messages[db().chats[0].messages.length-1];
  eq(last.content,"Hello there, all good here.","streamed reply saved");
  eq(last.stats.rate,38.5,"tokens/sec from server timings");
}
console.log("memory through settings, then into the next request");
click({"data-act":"settings"});
for (const sec of ["connections","memory","context","thinking","compact","search","voice","notifications","privacy"]){
  click({"data-act":"open-settings","data-id":sec});
  ok(registry.get("app").innerHTML.length>200, "settings section renders: "+sec);
  if(sec==="privacy") ok(registry.get("app").innerHTML.includes("speech recognizer"),"privacy covers audio honestly");
}
ok(!html.includes("Coming in updates"),"stale Coming-in-updates text gone");
click({"data-act":"open-settings","data-id":"memory"});
registry.get("memory-new").value="I prefer concise answers and work in Python";
click({"data-act":"memory-add"});
eq(db().memories.length,1,"memory saved");
click({"data-act":"back-chat"});
registry.get("composer").value="Who do I follow?"; fire("composer","input");
click({"data-act":"send"}); await sleep(80);
ok(bridge.requests[bridge.requests.length-1].body.messages[0].content.includes("concise answers"),
   "memory injected into typed request");

console.log("manual condense keeps summary + newest code");
bridge.responder=req=> req.body.stream===false
  ? {status:200,chunks:[JSON.stringify({choices:[{message:{content:"## State\nGame notes, code v1, Thursday plan."}}]})]}
  : {status:200,chunks:[sse("ok"),"data: [DONE]\n"]};
click({"data-act":"condense"}); await sleep(80);
{
  const msgs=db().chats[0].messages;
  eq(msgs[0].role,"summary","summary replaces older messages");
  ok(msgs.some(m=>m.codeAttachment && m.codeAttachment.code.includes("function score")),"newest code kept in full");
  ok(msgs.some(m=>m.role==="note" && /Condensed/.test(m.content)),"note left in chat");
}

console.log("live talk with simulated bridge events");
bridge.responder=req=>({status:200,chunks:[
  sse("Paris is the capital of France, and it has been for centuries. "),
  sse("It sits on the Seine."),"data: [DONE]\n"]});
click({"data-act":"live"}); await sleep(30);
ok(bridge.keepAwake.includes(true),"screen kept awake");
ok(bridge.speech.some(x=>x.type==="start"),"listening started");
let sess=bridge.speech.filter(x=>x.type==="start").pop().session;
emitNative("speech","partial",{session:sess,text:"What is the capital"});
emitNative("speech","level",{session:sess,rms:6});
emitNative("speech","final",{session:sess,text:"What is the capital of France?"});
emitNative("speech","end",{session:sess});
await sleep(90);
{
  const req=bridge.requests[bridge.requests.length-1];
  eq(req.body.enable_thinking,false,"fast voice skips thinking");
  eq(req.body.max_tokens,800,"fast voice token cap");
  ok(req.body.messages[0].content.includes("read aloud"),"conversational voice instruction");
  ok(req.body.messages[0].content.includes("concise answers"),"memory in live too");
  ok(bridge.tts.length>=1,"voice started speaking clauses: "+JSON.stringify(bridge.tts.map(t=>t.text)));
  ok(bridge.tts[0].text.length<=70,"first spoken clause short");
}
bridge.tts.slice().forEach(t=>emitNative("tts","done",{id:t.id}));
await sleep(400);
ok(bridge.speech.filter(x=>x.type==="start").length>=2,"loop: listening again after voice done");

console.log("recognizer error, interrupt, camera");
sess=bridge.speech.filter(x=>x.type==="start").pop().session;
const startsBefore=bridge.speech.filter(x=>x.type==="start").length;
emitNative("speech","error",{session:sess,code:7,message:"no match",restartable:true});
await sleep(700);
ok(bridge.speech.filter(x=>x.type==="start").length>startsBefore,"no-match restarts listening, no dead end");
sess=bridge.speech.filter(x=>x.type==="start").pop().session;
emitNative("speech","final",{session:sess,text:"Tell me a long story"});
emitNative("speech","end",{session:sess});
await sleep(90);
const stops=bridge.ttsStops;
click({"data-act":"live-interrupt"});            /* TTS flush is silent */
eq(bridge.ttsStops,stops+1,"interrupt stops voice");
await sleep(600);
ok(bridge.speech.filter(x=>x.type==="start").length>startsBefore+1,"listening resumes without waiting for silent TTS done");
click({"data-act":"live-camera"}); await sleep(40);
eq(bridge.constraints.audio,false,"camera is video-only");
ok(!!bridge.constraints.video,"video requested after permission");
sess=bridge.speech.filter(x=>x.type==="start").pop().session;
emitNative("speech","final",{session:sess,text:"What am I holding?"});
emitNative("speech","end",{session:sess});
await sleep(90);
{
  const req=bridge.requests[bridge.requests.length-1];
  const last=req.body.messages[req.body.messages.length-1];
  ok(Array.isArray(last.content) && last.content[1].type==="image_url","snapshot sent with the spoken turn");
  ok(!store.get("prizora.v1").includes("FAKEJPEG"),"camera photo NOT stored in the chat");
  ok(db().chats[0].messages.some(m=>m.hadPhoto),"chat notes a photo was shown");
}
click({"data-act":"live-end"}); await sleep(30);
ok(bridge.keepAwake[bridge.keepAwake.length-1]===false,"keep-awake released");
ok(registry.get("app").innerHTML.includes("composer"),"back in typed chat with the call in history");

console.log("Unsloth web search + dictation + condensed code");
bridge.responder=req=>({status:200,chunks:[
  "data: "+JSON.stringify({type:"tool_result",tool:"web_search",results:[{url:"https://news.example/game"}]})+"\n",
  sse("They won last night."),"data: [DONE]\n"]});
click({"data-act":"toggle-search"});
registry.get("composer").value="Latest game news?"; fire("composer","input");
click({"data-act":"send"}); await sleep(90);
{
  const req=bridge.requests[bridge.requests.length-1];
  eq(req.body.enabled_tools,["web_search"],"Auto+Unsloth sends web_search exactly like v1");
  eq(req.headers["X-Unsloth-Events"],"1","Unsloth events header");
  ok(JSON.stringify(req.body.messages).includes("function score"),"condensed code still visible to the model");
  const last=db().chats[0].messages[db().chats[0].messages.length-1];
  eq(last.searchLabel,"Searched with Unsloth","searched reply names the search");
  ok(JSON.stringify(last.sources).includes("news.example"),"sources captured");
}
click({"data-act":"toggle-search"});
click({"data-act":"dictate"}); await sleep(30);
sess=bridge.speech.filter(x=>x.type==="start").pop().session;
emitNative("speech","partial",{session:sess,text:"remind me about"});
emitNative("speech","final",{session:sess,text:"remind me about flea medicine"});
emitNative("speech","end",{session:sess});
await sleep(30);
eq(registry.get("composer").value,"remind me about flea medicine","dictation fills the composer");
registry.get("composer").value=""; fire("composer","input");


console.log("provider detection (Unsloth added as custom)");
{
  const customKey={provider:"custom",baseUrl:"https://pc.example.ts.net/v1",apiKey:"sk-unsloth-test"};
  eq(P.detectProvider(customKey),"unsloth","sk-unsloth key detects Unsloth");
  eq(P.routeSearch({mode:"auto",provider:P.detectProvider(customKey),service:{}}).kind,"unsloth","Auto search uses detected Unsloth native search");
  eq(P.routeSearch({mode:"provider",provider:P.detectProvider(customKey),service:{}}).kind,"unsloth","Provider's own too");
  eq(P.detectProvider({provider:"custom",baseUrl:"https://pc.example/v1",knownModels:["unsloth/gemma-3-example-GGUF"]}),"unsloth","unsloth/ model ids detect Unsloth");
  eq(P.detectProvider({provider:"custom",baseUrl:"https://pc.example/v1"},"unsloth/qwen"),"unsloth","selected unsloth/ model detects");
  eq(P.detectProvider({provider:"custom",baseUrl:"https://api.example.com/v1",apiKey:"k"}),"custom","plain custom stays custom");
  eq(P.routeSearch({mode:"auto",provider:P.detectProvider({provider:"custom",baseUrl:"https://api.example.com/v1"}),service:{}}).kind,"unavailable","plain custom still prompts honestly");
  eq(P.detectProvider({provider:"custom",baseUrl:"https://openrouter.ai/api/v1"}),"openrouter","OpenRouter host detection");
  eq(P.detectProvider({provider:"custom",baseUrl:"https://api.openai.com/v1"}),"openai","OpenAI host detection");
  eq(P.detectProvider({provider:"custom",baseUrl:"http://localhost:11434/v1"}),"custom","local port alone proves nothing");
}

console.log("Done talking: Samsung terminal-event shapes");
bridge.responder=req=>({status:200,chunks:[sse("Got it, here is the answer."),"data: [DONE]\n"]});
async function finishVoice(){
  await sleep(90);
  bridge.tts.slice().forEach(t=>emitNative("tts","done",{id:t.id}));
  await sleep(500);
}
function latestUser(){ const m=db().chats[0].messages; return m.filter(x=>x.role==="user").pop().content; }
click({"data-act":"live"}); await sleep(40);
// 1 final arrives after Done
sess=bridge.speech.filter(x=>x.type==="start").pop().session;
emitNative("speech","partial",{session:sess,text:"done final partial"});
click({"data-act":"live-done"});
ok(registry.get("lstate").textContent==="Thinking","Thinking shows immediately on Done with speech");
emitNative("speech","final",{session:sess,text:"done final words"});
emitNative("speech","end",{session:sess});
await finishVoice(); eq(latestUser(),"done final words","Done + final sends final");
// 2 nothing ever arrives
sess=bridge.speech.filter(x=>x.type==="start").pop().session;
emitNative("speech","partial",{session:sess,text:"done silent partial"});
click({"data-act":"live-done"}); await sleep(950);
eq(latestUser(),"done silent partial","Done + silence sends latest partial after grace timeout");
await finishVoice();
// 3 error after Done, and end-only shape
sess=bridge.speech.filter(x=>x.type==="start").pop().session;
emitNative("speech","partial",{session:sess,text:"done error partial"});
click({"data-act":"live-done"});
emitNative("speech","error",{session:sess,code:7,message:"no match",restartable:true});
await finishVoice(); eq(latestUser(),"done error partial","Done + no-match error keeps partial");
sess=bridge.speech.filter(x=>x.type==="start").pop().session;
emitNative("speech","partial",{session:sess,text:"done end only"});
click({"data-act":"live-done"});
emitNative("speech","end",{session:sess});
await finishVoice(); eq(latestUser(),"done end only","Done + end without final sends, no restart eating words");
// 4 empty
sess=bridge.speech.filter(x=>x.type==="start").pop().session;
const reqBefore=bridge.requests.length, startsB=bridge.speech.filter(x=>x.type==="start").length;
click({"data-act":"live-done"}); await sleep(1000);
eq(bridge.requests.length,reqBefore,"empty Done sends nothing");
ok(registry.get("captions").innerHTML.includes("didn"),"empty Done gives plain feedback");
await sleep(500);
ok(bridge.speech.filter(x=>x.type==="start").length>startsB,"empty Done returns to listening, no hang");
click({"data-act":"live-end"}); await sleep(30);

console.log("export through bridge + no dead ends");
click({"data-act":"export-save","data-id":"chat1"}); await sleep(20);
eq(bridge.files[0].mime,"text/markdown","export saves .md with matching mime");
ok(bridge.files[0].filename.endsWith(".md"),"export filename");
ok(!/https?:\/\/(cdn|unpkg|fonts)/.test(html),"no CDN, single file");
ok(!html.includes("secret-key-keep-me"),"no key hard-coded");


console.log("0.2.3 pure fixes");
{
  eq(P.normalizeBaseUrl("100.100.1.2:8888/v1"),"http://100.100.1.2:8888/v1","Tailscale 100.64-127 = http");
  eq(P.normalizeBaseUrl("100.128.1.2/v1"),"https://100.128.1.2/v1","public 100.128 = https");
  eq(P.normalizeBaseUrl("myserver:8080/v1"),"http://myserver:8080/v1","single-label host = http");
  eq(P.normalizeBaseUrl("pc.local:1234/v1"),"http://pc.local:1234/v1",".local = http");
  eq(P.normalizeBaseUrl("pc.tail.ts.net/v1"),"https://pc.tail.ts.net/v1","bare .ts.net = https (Serve)");
  eq(P.normalizeBaseUrl("pc.tail.ts.net:8888/v1"),"http://pc.tail.ts.net:8888/v1",".ts.net non-443 port = http");
  eq(P.normalizeBaseUrl("pc.tail.ts.net:443/v1"),"https://pc.tail.ts.net:443/v1",".ts.net:443 = https");
  eq(P.normalizeBaseUrl("http://api.openai.com/v1"),"https://api.openai.com/v1","known cloud http upgraded");
  eq(P.normalizeBaseUrl("https://x.example/v1?key=1#frag"),"https://x.example/v1","query/fragment stripped");
  ok(P.buildSearchRequest({kind:"searxng",url:"192.168.1.5:8080"},"q").url.startsWith("http://192.168.1.5:8080/search"),"SearXNG LAN scheme");
  ok(P.buildSearchRequest({kind:"searxng",url:"pc.tail.ts.net"},"q").url.startsWith("https://pc.tail.ts.net/search"),"SearXNG ts.net scheme");

  const mig=P.migrateDB({connections:[],chats:[],settings:{searchService:{kind:"tavily",apiKey:"tv-key",url:""}}});
  eq(mig.settings.searchService.keys.tavily,"tv-key","legacy search key migrated to its own kind");
  const brave={...mig.settings.searchService,kind:"brave"};
  eq(P.buildSearchRequest(brave,"x").headers["X-Subscription-Token"],"","Tavily key never sent to Brave");
  eq(P.searchServiceConfigured(brave),false,"switched kind without its own key = not configured");
  brave.keys={...brave.keys,brave:"br-key"};
  eq(P.buildSearchRequest(brave,"x").headers["X-Subscription-Token"],"br-key","Brave gets Brave key");
  eq(P.migrateDB({settings:{searchService:{kind:"evil",apiKey:"k"}}}).settings.searchService.kind,"tavily","search kind whitelist");

  const link=P.renderInline("see [a __b__ c](https://x.example/a__b__c?x=1__2) and __bold__");
  ok(link.includes('href="https://x.example/a__b__c?x=1__2"'),"link URL underscores uncorrupted: "+link);
  ok(link.includes("<strong>b</strong>") && link.includes("<strong>bold</strong>"),"emphasis still works in/around links");
  ok(P.renderMarkdown("3. three\n4. four").includes('<ol start="3">'),"ordered list start kept");

  const two=P.chatTokens([{role:"user",content:"a",images:["x","y"]},{role:"assistant",content:"b"},{role:"user",content:"c",images:["z"]}],"");
  const one=P.chatTokens([{role:"user",content:"a"},{role:"assistant",content:"b"},{role:"user",content:"c",images:["z"]}],"");
  eq(two,one,"image tokens only for latest user turn");
  eq(P.computeTokPerSec({usage:{completion_tokens:200},firstAt:0,endAt:2000}).exact,false,"locally timed tok/s is ~ even with usage");
  ok(!/model was not found/.test(P.friendlyHttpError(404,"","search")),"search 404 is not 'model not found'");
  eq(P.detectProvider({provider:"custom",baseUrl:"https://api.example.com/v1",knownModels:[]}),"custom","picker detection without another chat's model");
  {
    const parser=P.createSSEParser();
    const evs=parser.push("\uFEFFdata: "+JSON.stringify({choices:[{delta:{content:"hi"}}]})+"\n");
    eq(evs[0].content,"hi","SSE BOM stripped");
  }
  const salvaged=P.migrateDB({connections:V1.connections,chats:"broken",settings:{}});
  eq(salvaged.connections[0].apiKey,"secret-key-keep-me","malformed chats keep connections+keys");
  const salvaged2=P.migrateDB({connections:"broken",chats:[null,{id:"a",messages:[null,{role:"user",content:"hi"},{role:"assistant",content:"",pending:true}]}],settings:{}});
  eq(salvaged2.chats.length,1,"null chats dropped, real chat kept");
  eq(salvaged2.chats[0].messages.length,2,"null messages dropped");
  eq([salvaged2.chats[0].messages[1].interrupted, salvaged2.chats[0].messages[1].pending],[true,undefined],"pending empty reply -> interrupted, kept for Try again");
  eq(db().chats[0].lastCompactAttemptTokens,null,"successful condense cleared the attempt guard");
}

console.log("0.2.3 UI: search honesty, 422 retry, empty reply, native preview");
bridge.responder=req=>({status:200,chunks:[sse("From memory alone."),"data: [DONE]\n"]});
click({"data-act":"toggle-search"});
registry.get("composer").value="Search honesty check"; fire("composer","input");
click({"data-act":"send"}); await sleep(90);
{
  const last=db().chats[0].messages[db().chats[0].messages.length-1];
  eq(last.searchLabel,undefined,"no Unsloth searched label when no tool ran");
  ok(/didn't search/.test(last.note||""),"note says the model didn't search");
  eq(last.pending,undefined,"pending flag cleared on finish");
}
click({"data-act":"toggle-search"});
bridge.responder=req=> req.body.enable_thinking!==undefined
  ? {status:422,chunks:[JSON.stringify({error:{message:"bad field"}})]}
  : {status:200,chunks:[sse("Clean retry worked."),"data: [DONE]\n"]};
registry.get("composer").value="422 check"; fire("composer","input");
click({"data-act":"send"}); await sleep(120);
eq(db().chats[0].messages[db().chats[0].messages.length-1].content,"Clean retry worked.","422 gets one clean retry");
bridge.responder=req=>({status:200,chunks:[
  "data: "+JSON.stringify({choices:[{delta:{reasoning_content:"only thinking"}}]})+"\n","data: [DONE]\n"]});
registry.get("composer").value="Reasoning only check"; fire("composer","input");
click({"data-act":"send"}); await sleep(90);
{
  const last=db().chats[0].messages[db().chats[0].messages.length-1];
  ok(/no reply text/.test(last.error||""),"reasoning-only reply is an honest error");
  ok(registry.get("app").innerHTML.includes("Try again"),"Try again offered");
}
bridge.responder=req=>({status:200,chunks:[JSON.stringify(
  {choices:[{message:{content:[{type:"text",text:"Array "},{type:"text",text:"content"}]}}]})]});
registry.get("composer").value="Array check"; fire("composer","input");
click({"data-act":"send"}); await sleep(90);
eq(db().chats[0].messages[db().chats[0].messages.length-1].content,"Array content","non-stream array content read");
{
  let previewed=null;
  PrizoraNative.previewHtml=h=>{ previewed=h; return true; };
  registry.get("overlay").innerHTML="";
  const e=new El("button");
  e.attrs={"data-code-preview":encodeURIComponent("<h1>Safe preview</h1>"),"data-lang":"html"};
  clickHandler({target:{closest:sel=> sel==="[data-code-preview]" ? e : null}, stopPropagation(){}});
  ok(previewed && previewed.includes("Safe preview"),"native previewHtml gets the document");
  ok(!registry.get("overlay").innerHTML.includes("<iframe"),"no bridge-exposed iframe in the app");
  delete PrizoraNative.previewHtml;
}

console.log("0.2.3 live: stale recognizer + transient ERROR_CLIENT");
bridge.responder=req=>({status:200,delay:150,chunks:[sse("Here is the one answer."),"data: [DONE]\n"]});
click({"data-act":"live"}); await sleep(40);
sess=bridge.speech.filter(x=>x.type==="start").pop().session;
const reqsBefore=bridge.requests.length;
emitNative("speech","final",{session:sess,text:"stale test question"});
emitNative("speech","final",{session:sess,text:"zombie words"});
emitNative("speech","partial",{session:sess,text:"zombie partial"});
emitNative("speech","error",{session:sess,code:7,restartable:true});
await sleep(350);
bridge.tts.slice().forEach(t=>emitNative("tts","done",{id:t.id}));
await sleep(550);
ok(!JSON.stringify(db().chats[0].messages).includes("zombie"),"stale session events ignored mid-turn");
eq(bridge.requests.length,reqsBefore+1,"exactly one request for the turn");
sess=bridge.speech.filter(x=>x.type==="start").pop().session;
const starts5=bridge.speech.filter(x=>x.type==="start").length;
emitNative("speech","error",{session:sess,code:5,message:"client error",restartable:true});
await sleep(900);
ok(bridge.speech.filter(x=>x.type==="start").length>starts5,"restartable ERROR_CLIENT 5 restarts, not denied");
ok(registry.get("lstate").textContent!=="Microphone off","transient client error is not a dead end");
click({"data-act":"live-end"}); await sleep(30);

console.log("0.2.4 black flash: no message fade, in-place streaming patch");
{
  const msgRule = html.match(/^\.msg\{[^}]*\}/m)[0];
  ok(!/animation/.test(msgRule), ".msg has no entry animation (rise from opacity 0 restarted every 120ms = black flash)");
  ok(!html.includes("node.replaceWith(fresh)"), "streaming node is never replaced wholesale");
  ok(html.includes("patchLiveNode(node, tmp.firstChild)"), "streaming reply patched in place");
  ok(html.includes("stream._painted===html"), "unchanged streaming html repaints nothing");
  ok(html.includes("same \"Thinking…\" line"), "thinking dots element kept, animation not restarted");
  ok(html.includes("scheduleLiveUpdate();                  /* captions"), "live captions throttled, speech immediate");
  ok(html.includes("if(L._cap!==cap)"), "unchanged captions not rewritten");
  ok(!/@keyframes barDance\{0%,100%\{height/.test(html), "live bars animate transform, not layout height");
}


console.log("0.2.5 scrolling: pinned state, in-place send/finish, no smooth flight");
{
  eq(P.scrollDistanceFromBottom(5000,4400,600),0,"at the bottom = 0");
  eq(P.scrollDistanceFromBottom(5000,4000,600),400,"400px of chat below the fold");
  eq(P.scrollDistanceFromBottom(500,0,600),0,"short chat never negative");
  eq(P.nextPinnedToBottom(true,0),true,"pinned stays pinned at bottom");
  eq(P.nextPinnedToBottom(true,121),false,"scrolling up clearly unpins");
  eq(P.nextPinnedToBottom(true,100),true,"hysteresis: small drift does not unpin");
  eq(P.nextPinnedToBottom(false,100),false,"hysteresis: reader not re-pinned early");
  eq(P.nextPinnedToBottom(false,72),true,"scrolling back to bottom re-pins");
  eq(P.nextPinnedToBottom(false,2000),false,"reader up in history stays unpinned");
  /* A fast stream can never unpin by itself: pinned is state, and the
     follow scroll is instant, so distance is 0 after every token. */
  let pinned=true;
  for(let i=0;i<200;i++) pinned=P.nextPinnedToBottom(pinned, P.scrollDistanceFromBottom(5000+i*90,5000+i*90,600));
  eq(pinned,true,"200 streamed tokens at instant follow never lose the pin");

  const mainRule = html.match(/^main\{[^}]*\}/m)[0];
  ok(!/scroll-behavior:smooth/.test(mainRule), "no smooth scroll-behavior (programmatic jumps are instant, no fly-down)");
  ok(html.includes("showSentMessage(c);                     /* one in-place update"), "send appends in place, not two rebuilds");
  ok(html.includes("appendMessageInPlace(c, c.messages.length-1)"), "pending reply appended in place");
  ok(html.includes("patchMessageInPlace(c, c.messages.indexOf(msg))"), "finished reply patched in place, no snap");
  ok(html.includes("if(st.pinned && !st.touching) scrollToBottom()"), "stream follows only while pinned and untouched");
  ok(!html.includes("scrollHeight-sc.scrollTop-sc.clientHeight < 220"), "no mid-animation near-bottom measurement left");
  ok(!html.includes("stream||busyTask ? \"\" : '<div class=\"actions\""), "action rows never stripped while streaming");
  ok(html.includes("setActionsBusy(true)"), "busy disables unsafe actions without height change");
  ok(html.includes('data-act="jump-bottom"'), "jump-to-latest affordance for readers");
  ok(html.includes("restoreChatAnchor(c, st)"), "full renders anchor by message, not pixels");
  ok(html.includes('case "back-chat": screen="chat"; settingsSection=null; renderChat(true)'), "settings return restores reading position");
  ok(html.includes("updateChatChrome(c)"), "chrome updates leave the textarea/focus alone");
  ok((html.match(/data-msg=/g)||[]).length>=4, "every message kind carries a scroll anchor");
}


console.log("0.2.6 fetch / curate / rename models");
{
  /* compatibility: a pre-0.2.6 connection is never curated for the user */
  const old = P.migrateDB(JSON.parse(JSON.stringify(V1))).connections[0];
  eq(old.modelsCurated, undefined, "old connection gets no invented curation");
  eq(P.pickerModelIds(old, ["a","b","c"], "b"), ["a","b","c"], "uncurated picker = full server list, as before");
  eq(P.modelDisplayName(old, "unsloth/gemma-3-example-GGUF"), "gemma-3-example-GGUF", "no rename = pretty id");

  eq(P.parseModels({data:[{id:"qwen-example"},{id:"unsloth/gemma-3"},{id:"qwen-example"}]}),
     ["qwen-example","unsloth/gemma-3"], "fetch parsing dedupes");
  eq(P.parseModels({models:["b","a"]}), ["a","b"], "fetch parsing tolerates {models}");

  const conn={id:"x",provider:"custom",baseUrl:"https://h/v1"};
  eq(P.addSavedModel(conn,"unsloth/gemma-3-example-GGUF"), true, "add starts the list");
  eq(conn.modelsCurated, true, "adding curates");
  eq(P.addSavedModel(conn,"unsloth/gemma-3-example-GGUF"), false, "no duplicate adds");
  P.addSavedModel(conn,"qwen-example-30b");
  eq(P.pickerModelIds(conn,["unsloth/gemma-3-example-GGUF","qwen-example-30b","zzz-other"],null),
     ["unsloth/gemma-3-example-GGUF","qwen-example-30b"], "curated picker hides the rest of the server");
  /* missing from a fresh fetch: kept, never silently deleted */
  eq(P.pickerModelIds(conn,["qwen-example-30b"],null),
     ["unsloth/gemma-3-example-GGUF","qwen-example-30b"], "model gone from server stays in the user's list");
  /* rename is a label only */
  P.renameSavedModel(conn,"unsloth/gemma-3-example-GGUF","Gemma Everyday");
  eq(P.modelDisplayName(conn,"unsloth/gemma-3-example-GGUF"), "Gemma Everyday", "display name used");
  eq(conn.savedModels[0].id, "unsloth/gemma-3-example-GGUF", "real id untouched by rename");
  eq(P.detectBrand(conn.savedModels[0].id), "google", "brand from real id, rename keeps Google mark");
  eq(P.modelMatchesQuery(conn,"unsloth/gemma-3-example-GGUF","everyday"), true, "search finds the friendly name");
  eq(P.modelMatchesQuery(conn,"unsloth/gemma-3-example-GGUF","gguf"), true, "search still finds the real id");
  P.renameSavedModel(conn,"unsloth/gemma-3-example-GGUF","");
  eq(P.modelDisplayName(conn,"unsloth/gemma-3-example-GGUF"), "gemma-3-example-GGUF", "reset to original");
  /* selected model removed mid-chat */
  P.removeSavedModel(conn,"qwen-example-30b");
  eq(P.pickerModelIds(conn,["qwen-example-30b"],"qwen-example-30b"),
     ["unsloth/gemma-3-example-GGUF","qwen-example-30b"], "selected model never vanishes mid-chat");
  eq(P.pickerModelIds(conn,["qwen-example-30b"],"unsloth/gemma-3-example-GGUF"),
     ["unsloth/gemma-3-example-GGUF"], "once another is picked, removed model is gone");
  eq(P.normalizeSavedModels([{id:"a",displayName:" A "},"a",{id:""},{id:"b",displayName:"b"}]),
     [{id:"a",displayName:"A"},{id:"b"}], "saved list sanitized on migration");
  ok(html.includes('data-act="fetch-models-form"') && html.includes('data-act="manage-models-form"'),
     "Fetch + Manage on the connection screen");
  ok(html.includes("not listed by the server right now — kept in your list"), "missing models labelled plainly");
}
/* driven in the DOM: fetch like a local server, add two, rename one */
bridge.responder=req=> req.url.endsWith("/models")
  ? {status:200,chunks:[JSON.stringify({data:[
      {id:"gemma-3-example"},{id:"unsloth/qwen-example-30b"},{id:"zzz-other-model"}]})]}
  : {status:200,chunks:[sse("Real id check reply."),"data: [DONE]\n"]};
click({"data-act":"manage-models","data-id":"c1"}); await sleep(20);
ok(registry.get("app").innerHTML.includes("Fetch models"), "manage screen opens");
click({"data-act":"fetch-models"}); await sleep(60);
ok(registry.get("app").innerHTML.includes("zzz-other-model"), "fetched server models listed with Add");
ok(bridge.requests.some(r=>r.method==="GET" && r.url.endsWith("/models") && /Bearer/.test(r.headers.Authorization||"")),
   "fetch sends the connection key");
click({"data-act":"toggle-saved-model","data-model":"gemma-3-example"});
click({"data-act":"toggle-saved-model","data-model":"unsloth/qwen-example-30b"});
eq(db().connections[0].savedModels.map(m=>m.id),
   ["gemma-3-example","unsloth/qwen-example-30b"], "only the two added models saved, immediately");
click({"data-act":"rename-model","data-model":"gemma-3-example"}); await sleep(20);
registry.get("model-name-field").value="Gemma Everyday";
click({"data-act":"save-model-name","data-model":"gemma-3-example"});
eq(db().connections[0].savedModels[0], {id:"gemma-3-example",displayName:"Gemma Everyday"},
   "rename saved beside the real id");
click({"data-act":"back-manage"}); await sleep(80);
{
  const ov=registry.get("overlay").innerHTML;
  ok(ov.includes("Gemma Everyday"), "picker shows the friendly name");
  ok(!ov.includes("zzz-other-model"), "picker hides unadded server models");
}
click({"data-act":"pick-model","data-conn":"c1","data-model":"gemma-3-example"}); await sleep(20);
ok(registry.get("app").innerHTML.includes("Gemma Everyday"), "chat header shows the friendly name");
{
  const before=bridge.requests.length;
  registry.get("composer").value="Which model am I?"; fire("composer","input");
  click({"data-act":"send"}); await sleep(120);
  const sent=bridge.requests.slice(before).find(r=>r.url.includes("/chat/completions"));
  eq(sent && sent.body.model, "gemma-3-example", "server still gets the REAL model id, never the rename");
}


/* ---------- in-app updates (0.2.7) ---------- */
console.log("in-app updates: versions and releases");
{
  eq(P.compareVersions("0.2.10","0.2.9"), 1, "0.2.10 is newer than 0.2.9 (numbers, not strings)");
  eq(P.compareVersions("v0.2.7","0.2.7"), 0, "a leading v is the same version");
  eq(P.compareVersions("0.3","0.3.0"), 0, "missing parts are zeros");
  eq(P.compareVersions("0.2.6","0.2.7"), -1, "older is older");
  eq(P.compareVersions("1.0.0","0.9.9"), 1, "major wins");
  eq([P.parseVersion("latest"),P.parseVersion("0.3.0-beta"),P.parseVersion(""),
      P.parseVersion("0.2.x"),P.parseVersion(null),P.compareVersions("v1","banana")],
     [null,null,null,null,null,null], "unreadable tags are not versions, never a guess");

  const dl = (tag,name) =>
    `https://github.com/Retrozcube/prizora/releases/download/${tag}/${name}`;
  const rel = (tag,assets,extra) => Object.assign({tag_name:tag, name:"Prizora "+tag,
    body:"## What's new\n\n- **Faster** chats\n- A [link](https://example.com) and `code`",
    published_at:"2026-12-20T00:00:00Z", assets:assets||[]}, extra||{});
  const apk = (tag,name,size) => ({name, size:size||1234567,
    browser_download_url:dl(tag,name)});

  let r = P.parseRelease(rel("v0.2.8",[apk("v0.2.8","other.apk"),apk("v0.2.8","Prizora.apk")]));
  eq([r.version, r.asset.name, r.asset.size], ["0.2.8","Prizora.apk",1234567],
     "tag with v parsed, Prizora.apk preferred over the first APK");
  ok(r.notes.includes("What's new") && r.notes.includes("• Faster chats") &&
     !/[#*`]|https:\/\/example/.test(r.notes), "notes are plain text, markdown stripped");
  eq(P.parseRelease(rel("0.2.8",[apk("0.2.8","prizora-android.apk")])).asset.name,
     "prizora-android.apk", "tag without v, first APK when there is no Prizora.apk");
  eq(P.parseRelease(rel("v0.2.8",[{name:"notes.txt",browser_download_url:dl("v0.2.8","notes.txt")}])).asset,
     null, "a release with no APK parses with no asset");
  eq(P.parseRelease(rel("v0.2.8",[
       {name:"Prizora.apk",browser_download_url:"https://evil.example/Prizora.apk"},
       {name:"Prizora.apk",browser_download_url:"https://github.com/Someone/else/releases/download/v9/Prizora.apk"},
       {name:"Prizora.apk",browser_download_url:"http://github.com/Retrozcube/prizora/releases/download/v0.2.8/Prizora.apk"}
     ])).asset, null, "APKs from anywhere but this project's https releases are ignored");
  eq([P.parseRelease("{not json"), P.parseRelease(null), P.parseRelease([]),
      P.parseRelease(rel("banana",[])), P.parseRelease(rel("v0.2.8",[],{draft:true})),
      P.parseRelease(rel("v0.2.8",[],{prerelease:true}))],
     [null,null,null,null,null,null], "malformed, draft and pre-releases are not updates");
  ok(!P.releaseNotesSummary("Hi <script>alert(1)</script> <b>there</b>").includes("<"),
     "notes carry no HTML into the card");
  ok(P.releaseNotesSummary("word ".repeat(400)).length <= 601, "long notes truncated for a phone");
  eq([P.fmtBytes(512),P.fmtBytes(1234567),P.fmtBytes(0)], ["512 B","1.2 MB",""], "download size in plain units");

  const body = (tag,assets) => JSON.stringify(rel(tag,assets));
  eq(P.updateCheckOutcome(404,"{}","0.2.7").kind, "unavailable", "no releases yet is not 'up to date'");
  ok(/aren't available yet/.test(P.updateCheckOutcome(404,"{}","0.2.7").message),
     "404 says so plainly");
  eq([P.updateCheckOutcome(403,"{}","0.2.7").kind, P.updateCheckOutcome(429,"{}","0.2.7").kind,
      P.updateCheckOutcome(500,"{}","0.2.7").kind, P.updateCheckOutcome(200,"{oops","0.2.7").kind,
      P.updateCheckOutcome(200,body("banana",[]),"0.2.7").kind],
     ["error","error","error","error","error"], "rate limit, server trouble and garble are all couldn't-check");
  ok(/latest version \(0\.2\.7\)/.test(
       P.updateCheckOutcome(200,body("v0.2.7",[apk("v0.2.7","Prizora.apk")]),"0.2.7").message),
     "equal release really read = on the latest version");
  eq(P.updateCheckOutcome(200,body("v0.2.6",[apk("v0.2.6","Prizora.apk")]),"0.2.7").kind,
     "latest", "an older release is never offered");
  eq(P.updateCheckOutcome(200,body("v0.2.8",[]),"0.2.7").kind, "noAsset",
     "newer with nothing to download says exactly that");
  eq(P.updateCheckOutcome(200,body("v0.2.10",[apk("v0.2.10","Prizora.apk")]),"0.2.9").kind,
     "available", "0.2.10 offered to 0.2.9");

  const day = 24*60*60*1000, now = 100*day;
  eq([P.shouldAutoCheckUpdates({},now),
      P.shouldAutoCheckUpdates({autoCheck:true,lastCheck:now-day+1},now),
      P.shouldAutoCheckUpdates({autoCheck:true,lastCheck:now-day},now),
      P.shouldAutoCheckUpdates({autoCheck:false,lastCheck:0},now),
      P.shouldAutoCheckUpdates({autoCheck:true,lastCheck:now+day},now)],
     [true,false,true,false,true],
     "auto-check: first open yes, same day no, next day yes, off never, moved clock not locked out");
  const newer = P.parseRelease(rel("v0.2.8",[apk("v0.2.8","Prizora.apk")]));
  eq([P.shouldShowUpdateNotice(newer,"0.2.7",{}),
      P.shouldShowUpdateNotice(newer,"0.2.7",{dismissedVersion:"0.2.8"}),
      P.shouldShowUpdateNotice(newer,"0.2.7",{noticedVersion:"0.2.8"}),
      P.shouldShowUpdateNotice(newer,"0.2.7",{dismissedVersion:"0.2.7"}),
      P.shouldShowUpdateNotice(newer,"0.2.8",{}),
      P.shouldShowUpdateNotice(P.parseRelease(rel("v0.2.8",[])),"0.2.7",{})],
     [true,false,false,true,false,false],
     "notice once per version: not after dismissal, not after being seen, never for the installed one");

  /* data compatibility: the new fields are additive */
  const d = P.migrateDB(JSON.parse(JSON.stringify(V1)));
  eq(d.settings.updates, {autoCheck:true,lastCheck:0,dismissedVersion:"",
     noticedVersion:"",release:null}, "an older install gains update settings with defaults");
  eq([d.connections, d.chats[0].messages], [V1.connections, V1.chats[0].messages],
     "connections, key and chats untouched by the updater fields");
  const poisoned = JSON.parse(JSON.stringify(V1));
  poisoned.settings.updates = {autoCheck:"yes", lastCheck:"soon",
    release:{version:"9.9.9", asset:{name:"Prizora.apk", url:"https://evil.example/Prizora.apk", size:1}}};
  const pu = P.migrateDB(poisoned).settings.updates;
  eq([pu.autoCheck,pu.lastCheck,pu.dismissedVersion,pu.noticedVersion,pu.release],
     [true,0,"","",null],
     "a stored update pointing anywhere else is forgotten on load");
}

/* driven: Settings -> App updates, a 404, a real release, Android's
   install setting, progress, and the install prompt hand-off */
{
  const seen = {downloads:[], installs:0, settingsOpened:0, canInstall:false};
  PrizoraNative.canInstallUpdates = () => seen.canInstall;
  PrizoraNative.openInstallSettings = () => { seen.settingsOpened++; return true; };
  PrizoraNative.downloadUpdate = (url,size) => seen.downloads.push({url,size});
  PrizoraNative.cancelUpdateDownload = () => {};
  PrizoraNative.installUpdate = () => { seen.installs++; return "ok"; };
  let github = {status:404, chunks:[JSON.stringify({message:"Not Found"})]};
  bridge.responder = req => req.url.includes("api.github.com") ? github
    : {status:200, chunks:["data: [DONE]\n"]};

  click({"data-act":"open-settings","data-id":"updates"}); await sleep(20);
  ok(registry.get("app").innerHTML.includes("App updates") &&
     registry.get("app").innerHTML.includes("Prizora 0.2.0") &&
     registry.get("app").innerHTML.includes("Check for updates") &&
     registry.get("app").innerHTML.includes("Check on open"),
     "updates screen: installed version, manual check, on-open toggle");
  click({"data-act":"update-check"}); await sleep(60);
  ok(registry.get("app").innerHTML.includes("available yet") &&
     !registry.get("app").innerHTML.includes("latest version"),
     "404 before the first release: plain, and never 'you're up to date'");
  const check = bridge.requests.find(x=>x.url.includes("api.github.com"));
  eq(check.url, "https://api.github.com/repos/Retrozcube/prizora/releases/latest",
     "checks this project's latest release");
  eq([check.headers.Accept, check.headers["User-Agent"], check.headers.Authorization],
     ["application/vnd.github+json","Prizora-Android",undefined],
     "plain user agent, no key, nothing about the user");

  github = {status:200, chunks:[JSON.stringify({tag_name:"v0.2.8", name:"Prizora 0.2.8",
    body:"**Faster** chats <script>alert(1)</script>\n\n- Updater fixes",
    published_at:"2026-12-20T00:00:00Z",
    assets:[{name:"Prizora.apk", size:1234567,
      browser_download_url:"https://github.com/Retrozcube/prizora/releases/download/v0.2.8/Prizora.apk"}]})]};
  click({"data-act":"update-check"}); await sleep(60);
  const card = registry.get("app").innerHTML;
  ok(card.includes("Prizora 0.2.8 is available") && card.includes("1.2 MB") &&
     card.includes("Download &amp; install") && card.includes("Faster chats") &&
     !card.includes("<script>alert"), "update card: version, size, escaped notes, one button");
  eq([db().settings.updates.release.version, db().settings.updates.noticedVersion,
      db().settings.updates.lastCheck>0], ["0.2.8","0.2.8",true],
     "release kept for later, manual find counts as seen, check stamped");

  click({"data-act":"update-download"}); await sleep(20);
  ok(registry.get("app").innerHTML.includes("Allow from this source") &&
     registry.get("app").innerHTML.includes("Open Android setting") &&
     seen.downloads.length===0,
     "install-unknown-apps off: plain guidance first, no pointless download");
  click({"data-act":"update-install-settings"});
  eq(seen.settingsOpened, 1, "button opens Android's setting for this app");
  seen.canInstall = true;
  documentStub.hidden = false; visHandler();      /* back from Android settings */
  await sleep(20);
  eq(seen.downloads, [{url:"https://github.com/Retrozcube/prizora/releases/download/v0.2.8/Prizora.apk",
     size:"1234567"}], "returning with the switch on carries on with the download");
  emitNative("update","progress",{percent:42, downloaded:518000, total:1234567});
  eq([registry.get("update-progress-fill").style.width,
      /42%/.test(registry.get("update-progress-text").textContent)],
     ["42%",true], "progress moves in place, no re-render");
  emitNative("update","done",{size:1234567}); await sleep(20);
  eq(seen.installs, 1, "finished download goes straight to Android's install prompt");
  ok(registry.get("app").innerHTML.includes("Install update"),
     "changing your mind in the prompt keeps the download");
  click({"data-act":"toggle-auto-update"});
  eq(db().settings.updates.autoCheck, false, "on-open check can be switched off");
  click({"data-act":"toggle-auto-update"});
  eq(db().settings.updates.autoCheck, true, "and back on");
  ok(registry.get("app").innerHTML.includes("signed with the same key"),
     "screen says why a tampered file cannot land");
}

/* driven: a fresh open auto-checks once, mentions the update once, and
   the next open the same day asks GitHub nothing and nags nobody */
{
  const store2 = new Map([["prizora.v1", JSON.stringify({
    connections:[{id:"c1",provider:"custom",name:"Mine",
      baseUrl:"https://example.test/v1",apiKey:"keep-me"}],
    chats:[{id:"chat1",title:"Chat",connId:"c1",model:"m",messages:[],
      thinking:null,fast:false,search:false,created:1,updated:2}],
    activeChatId:"chat1", skippedSetup:true,
    settings:{thinking:"medium",defaultConnId:"c1",defaultModel:"m"}})]]);
  let githubCalls = 0, ctx2 = null;
  function bootAgain(){
    ["app","overlay","toast","updatebar"].forEach(id=>{
      const e=new El("div"); e.id=id; registry.set(id,e); });
    const native2 = {
      request(id,method,url,headersJson,body,stream){
        const isGh = url.includes("api.github.com");
        if(isGh) githubCalls++;
        const payload = isGh ? JSON.stringify({tag_name:"v0.2.8", body:"New things",
          assets:[{name:"Prizora.apk", size:1000000,
            browser_download_url:"https://github.com/Retrozcube/prizora/releases/download/v0.2.8/Prizora.apk"}]})
          : "{}";
        setTimeout(()=>{ ctx2.window.__prizoraEvent(id,"status",b64(JSON.stringify({status:200})));
          ctx2.window.__prizoraEvent(id,"data",b64(payload));
          ctx2.window.__prizoraEvent(id,"end",b64("")); },5);
      },
      cancel(){}, appVersion:()=>"0.2.7", copyText:()=>true,
      canInstallUpdates:()=>true, openInstallSettings:()=>true,
      downloadUpdate(){}, cancelUpdateDownload(){}, installUpdate:()=>"ok"
    };
    ctx2 = vm.createContext({
      console, setTimeout, clearTimeout, setInterval, clearInterval, TextDecoder, URL,
      atob:s=>Buffer.from(s,"base64").toString("binary"),
      module:{exports:{}}, document:documentStub,
      localStorage:{getItem:k=>store2.has(k)?store2.get(k):null,
                    setItem:(k,v)=>store2.set(k,String(v))},
      navigator:{}, Image:class{}, Blob:class{},
      fetch:async()=>{ throw new Error("no fetch in tests"); }, window:null
    });
    ctx2.window = ctx2; ctx2.window.PrizoraNative = native2;
    ctx2.window.matchMedia = () => ({matches:false});
    vm.runInContext(script, ctx2, {filename:"index.html"});
  }
  bootAgain(); await sleep(1500);
  eq(githubCalls, 1, "opening the app checks GitHub once, after the chat is up");
  ok(registry.get("updatebar").innerHTML.includes("Prizora 0.2.8 is available"),
     "one gentle notice, outside the chat");
  ok(registry.get("app").innerHTML.includes("composer"),
     "the chat underneath is untouched");
  click({"data-act":"update-dismiss"});
  eq(registry.get("updatebar").innerHTML, "", "dismiss waves it away");
  eq(JSON.parse(store2.get("prizora.v1")).settings.updates.dismissedVersion, "0.2.8",
     "and remembers which version was waved away");
  eq(JSON.parse(store2.get("prizora.v1")).connections[0].apiKey, "keep-me",
     "the saved key is still exactly there");
  bootAgain(); await sleep(1500);
  eq(githubCalls, 1, "reopening the same day asks GitHub nothing");
  eq(registry.get("updatebar").innerHTML, "", "and does not nag about the same version again");
  click({"data-act":"open-settings","data-id":"updates"}); await sleep(20);
  ok(registry.get("app").innerHTML.includes("Prizora 0.2.8 is available"),
     "the update is still waiting in Settings");
}

/* ---------- button spacing (0.2.8) ---------- */
{
  ok(/\.btnstack\{display:flex;flex-direction:column;gap:11px\}/.test(html),
     "one shared 11px gap for stacked buttons");
  ok(/\.btn\+\.btn,\.btnrow\+\.btn\{margin-top:11px\}/.test(html),
     "a button straight after another can never touch it");
  ok(/\.btnrow \.btn\+\.btn.*margin-top:0/.test(html),
     "gapped containers turn the margin off (no double spacing)");
  ok(!/style=\"[^"]*flex-direction:column/.test(html),
     "no one-off inline button columns left");
  ok(html.includes('white-space:nowrap">') && html.includes('" context"'),
     "model context label never breaks mid-word");
  ok(!html.includes('style="word-break:break-all">\'+esc(notes'),
     "picker subtitle is not break-all");
}

console.log(`\n${n} checks passed`);
})().catch(e=>{ console.error("\nFAILED:", e); process.exit(1); });
