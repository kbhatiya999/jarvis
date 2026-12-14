exec(open('head.py').read())
import json
def H(x): return '{{ '+x+' }}'
GROUPS={'cal':['day','week','month'],'eng':['next','waiting','check'],'para':['proj','areas','res','arch'],'tray':['clarify','sync'],'fold':['do','plan']}
SHEETS=['chat','capture','filter','move','notthis','appt','outcome','date','extract','folder','areafolder','addnote']
TICKS=['a','b','c','d','e','f','g','h','i','j']
FOLDS=['h5','h4','h3']

def tag(t,x): return f'<div style="font-size:11px;letter-spacing:1.4px;font-weight:600;color:{t.ac}">{x}</div>'
def soft(t,x,s=13): return f'<div style="font-size:{s}px;color:{t.soft};line-height:1.45">{x}</div>'
def row(x,gap=8): return f'<div style="display:flex;gap:{gap}px;flex-wrap:wrap;align-items:center">{x}</div>'
def card(t,inner,extra=''): return f'<div style="padding:14px 16px;border-radius:22px;background:{t.card};display:flex;flex-direction:column;gap:10px;{extra}">{inner}</div>'
def seg(t,g,labels):
    return '<div style="display:flex;gap:6px;padding:4px;border-radius:99px;background:rgba(255,255,255,.08);align-self:flex-start">'+''.join(
        f'<button onClick="{H("go_"+g+"_"+k)}" style="min-height:38px;padding:0 15px;border-radius:99px;border:0;background:transparent;font-size:13px;font-weight:600;{H("on_"+g+"_"+k)}">{l}</button>' for k,l in zip(GROUPS[g],labels))+'</div>'
def when(flag,x): return f'<sc-if value="{H(flag)}">{x}</sc-if>'
def tick(t,k): return f'<button aria-label="Done" onClick="{H("t_"+k)}" style="width:32px;height:32px;flex:none;border-radius:50%;border:2px solid {t.ac};background:transparent;color:{t.on};font-weight:700;{H("d_"+k)}">{H("m_"+k)}</button>'
def item(t,k,title,sub,right=''):
    return f'<div style="display:flex;gap:12px;align-items:center">{tick(t,k)}<div style="flex:1;min-width:0"><div style="font-size:16px;{H("n_"+k)}">{title}</div>{soft(t,sub) if sub else ""}</div>{right}</div>'
def diamond(t,when_,title,sub=''):
    return f'<div style="display:flex;gap:14px"><div style="width:32px;display:flex;justify-content:center;padding-top:7px"><span style="width:12px;height:12px;background:#8FB8FF;transform:rotate(45deg)"></span></div><button onClick="{H("open_appt")}" style="border:0;background:transparent;text-align:left;padding:0"><div style="font-size:13px;color:{t.soft}">{when_}</div><div style="font-size:18px">{title}</div>{soft(t,sub) if sub else ""}</button></div>'
def gap(t,x): return f'<div style="margin-left:46px;font-size:13px;color:{t.soft}">{x}</div>'
def ptag(t,x): return f'<button onClick="{H("pf")}" style="font-size:12px;padding:3px 9px;border-radius:99px;border:0;background:rgba(143,184,255,.16);color:#BFD3FF">{x}</button>'

def topbar(t,title,sub,tray=True):
    pill=f'<a href="InTray{t.suf}.dc.html" style="display:flex;align-items:center;min-height:38px;padding:0 13px;border-radius:99px;background:{t.ac};color:{t.on};font-size:13px;font-weight:600">In-Tray 4</a>' if tray else ''
    return (f'<div style="display:flex;align-items:center;gap:8px"><div style="flex:1;min-width:0"><div style="font-size:22px;font-weight:600;white-space:nowrap;overflow:hidden;text-overflow:ellipsis">{title}</div><div style="font-size:13px;color:{t.soft}">{sub}</div></div>'
            f'{pill}{rbtn(t,"Search",SEARCH,"noop")}{rbtn(t,"Stealth",EYE,"stealth")}{rbtn(t,"Settings",GEAR,"noop")}</div>')

def strip(t,compact=False):
    bars=''.join(f'<span style="width:3px;height:18px;border-radius:3px;background:{t.ac};animation:eq {.35+i%4*.12:.2f}s ease-in-out {-i*.11:.2f}s infinite alternate"></span>' for i in range(5))
    return (when('toast',f'<div style="align-self:center;display:flex;align-items:center;gap:10px;padding:2px 4px 2px 16px;border-radius:99px;background:#1F2536;font-size:14px">{H("toastText")}{btn(t,"Undo","undo")}</div>')+
      f'<div style="padding:8px;border-radius:26px;background:{t.sheet};display:flex;flex-direction:column;gap:6px">'
      f'<button onClick="{H("open_chat")}" style="border:0;background:transparent;text-align:left;padding:2px 8px">'+(f'<div style="font-size:14px;color:{t.soft}">Capture a thought or talk to Jarvis</div>' if compact else f'<div style="font-size:11px;letter-spacing:1.2px;color:{t.ac}">{H("why")}</div><div style="font-size:15px;font-weight:600;white-space:nowrap;overflow:hidden;text-overflow:ellipsis">{H("line1")}</div>')+'</button>'
      f'<div style="display:flex;align-items:center;gap:8px">{"" if compact else btn(t,"Start","start","go")+btn(t,"Not this","open_notthis")}<div style="flex:1"></div>'
      +when('live',f'<div style="display:flex;gap:3px;align-items:center">{bars}</div>')+
      f'{rbtn(t,"Talk to Jarvis",MIC,"mic",t.ac,t.on,46)}{rbtn(t,"Capture",PLUS,"open_capture")}</div></div>')

def tabs(t,cur):
    out=''
    for n,f in [('Calendar','Calendar'),('Engage','Engage'),('PARA','Para'),('Horizons','Horizons')]:
        on=n==cur
        out+=f'<a href="{f}{t.suf}.dc.html" style="display:flex;align-items:center;min-height:42px;padding:0 15px;border-radius:99px;font-size:14px;font-weight:600;background:{t.fg if on else "transparent"};color:{"#0B0F1E" if on else t.soft}">{n}</a>'
    return f'<div style="display:flex;justify-content:center;gap:2px">{out}</div>'

# ---------- screens ----------
def calendar(t):
    info=f'<div style="display:flex;gap:8px;overflow-x:auto;scrollbar-width:none">'+''.join(f'<span style="flex:none;font-size:13px;padding:6px 11px;border-radius:12px;background:rgba(255,255,255,.08)">{x}</span>' for x in ['Flight AI 142 · gate B7','Tickler: insurance renewal','Bank holiday Fri'])+'</div>'
    day=(info+f'<div><div style="font-size:13px;color:{t.ac}">Next, in 40 minutes</div><div style="font-size:34px;font-weight:300;line-height:1.1">Dentist</div>{soft(t,"Leave at 10:30",14)}</div>'
      +diamond(t,'11:00 to 11:45 · leave at 10:30','Dentist')+gap(t,'Free for two hours')+diamond(t,'14:00 to 15:00 · weekly','Design review')+gap(t,'Free after 15:00')
      +tag(t,'DUE THIS DAY')+item(t,'a','Pay the water bill','Day-specific action')
      +f'<div style="display:flex;flex-direction:column;gap:8px">'+item(t,'b','Renew passport','<span style="color:#FFB4A6">Missed Thursday</span>')
      +f'<div style="margin-left:44px">{row(btn(t,"Do now","noop","go")+btn(t,"Next action","unsched","move")+btn(t,"New date","open_date","move")+btn(t,"Drop","noop","drop"))}</div><div style="margin-left:44px">{btn(t,"2 more overdue","noop")}</div></div>'
      +card(t,row(f'<div style="flex:1;font-size:14px">Weekly review is due</div><a href="Review.dc.html" style="padding:10px 16px;border-radius:99px;background:#66E3A4;color:#062014;font-size:14px;font-weight:600">Start</a>')))
    week=''.join(f'<div style="display:flex;gap:12px;padding:10px 0;border-bottom:1px solid rgba(255,255,255,.07)"><div style="width:44px;font-size:13px;color:{t.soft}">{d}</div><div style="flex:1;font-size:14px">{x}</div></div>' for d,x in [('Mon 14','Dentist 11:00 · Design review 14:00'),('Tue 15','Free · tickler: insurance renewal arrives'),('Wed 16','Haircut 17:00'),('Thu 17','Tax form due'),('Fri 18','Holiday · Flight 18:40'),('Sat 19','Free'),('Sun 20','Weekly review')])
    cells=''.join(f'<div style="height:40px;display:flex;flex-direction:column;align-items:center;justify-content:center;border-radius:12px;font-size:13px;{"background:"+t.fg+";color:#0B0F1E" if n==14 else ""}">{n if n>0 else ""}<span style="width:4px;height:4px;border-radius:2px;margin-top:3px;background:{t.ac if n in (14,16,17,18,20,23,29) else "transparent"}"></span></div>' for n in [0]+list(range(1,32))+[0,0,0])
    month=f'<div style="display:grid;grid-template-columns:repeat(7,1fr);gap:4px">'+''.join(f'<div style="text-align:center;font-size:12px;color:{t.soft}">{d}</div>' for d in 'MTWTFSS')+cells+'</div>'
    return tag(t,'GTD · HARD LANDSCAPE')+seg(t,'cal',['Day','Week','Month']), when('is_cal_day',day)+when('is_cal_week',week)+when('is_cal_month',month)

def engage(t):
    ctx='<div style="display:flex;gap:8px;overflow-x:auto;scrollbar-width:none;align-items:center">'+''.join(f'<span style="flex:none;font-size:13px;padding:8px 13px;border-radius:99px;{"background:"+t.ac+";color:"+t.on if i==0 else "background:rgba(255,255,255,.1)"}">{c}</span>' for i,c in enumerate(['desk','home','calls','errands','anywhere','+']))+'</div>'
    nt=btn(t,'Not this','open_notthis','soft','padding:0 12px;font-size:13px;min-height:38px')
    nxt=(f'<div style="display:flex;gap:8px;align-items:center"><div style="flex:1;min-width:0;padding-right:4px;mask-image:linear-gradient(90deg,#000 85%,transparent)">{ctx}</div>'+btn(t,"Filter","open_filter","soft","flex:none;padding:0 12px;font-size:13px;min-height:38px")+'</div>'
      +item(t,'c','Fill the passport form',ptag(t,'Passport renewal')+' · 15 min · high')
      +item(t,'d','Reply to the team note','')+item(t,'e','Draft the meetup talk',ptag(t,'Talk at the meetup')+' · low energy'))
    wait=''.join(card(t,row(f'<div style="flex:1"><div style="font-size:16px">{a}</div>{soft(t,b)}</div>'+btn(t,"Follow up","noop","move","padding:0 12px;font-size:13px"))) for a,b in [('Invoice from the plumber','Ravi · since 5 Dec'),('Quote from the painter','Asha · since 12 Dec')])
    chk=card(t,row(f'<div style="flex:1;font-size:16px;font-weight:600">Leaving the house</div>'+btn(t,"Reset","reset","move","padding:0 12px;font-size:13px"))+item(t,'f','Keys and wallet','')+item(t,'g','Charger','')+item(t,'h','Water bottle',''))
    return seg(t,'eng',['Next','Waiting','Checklists']), when('is_eng_next',tag(t,'GTD · NEXT ACTIONS')+nxt)+when('is_eng_waiting',tag(t,'GTD · WAITING FOR')+wait)+when('is_eng_check',tag(t,'GTD · CHECKLISTS')+chk)

def para(t):
    def folder(n,sub,pend='',opens='folder'):
        p=f'<div style="font-size:12px;color:#FFD48A">{pend}</div>' if pend else ''
        return f'<div style="display:flex;align-items:center;gap:12px;padding:12px 0;border-bottom:1px solid rgba(255,255,255,.07)"><span style="width:34px;height:34px;flex:none;border-radius:10px;background:rgba(255,255,255,.1);display:flex;align-items:center;justify-content:center;color:{t.ac}">{ic("<path d=\'M3 7h7l2 2h9v10H3z\'/>",18)}</span><div style="flex:1"><div style="font-size:16px">{n}</div>{soft(t,sub)}{p}</div>{btn(t,"Move","open_move","soft","padding:0 12px;font-size:13px;min-height:36px")}</div>'.replace('<div style="flex:1"><div style="font-size:16px">',f'<div style="flex:1" onClick="{H("open_"+opens)}"><div style="font-size:16px">')
    proj=soft(t,'Only projects with notes or links have a folder.')+folder('Passport renewal','3 notes · 1 link')+folder('Kitchen repaint','2 links','Moving to Archive · waiting for Gemini')+folder('Talk at the meetup','5 notes')
    areas=folder('Health','Standard: sleep 7 h, walk daily · 4 notes',opens='areafolder')+folder('Money','Standard: bills paid on time · 6 notes',opens='areafolder')+folder('Home','Standard: tidy, fixed within a week · 2 notes',opens='areafolder')
    res=folder('Recipes','12 notes')+folder('Interview prep','8 notes · 4 links')+folder('PARA and GTD','3 notes')
    arc=folder('Old flat move','Finished Oct · 9 notes')+folder('Learn tabla','Paused · 2 notes')
    return (seg(t,'para',['Projects','Areas','Resources','Archive'])+f'<div style="display:flex;align-items:center;gap:10px;padding:0 14px;min-height:44px;border-radius:99px;background:rgba(255,255,255,.08);color:{t.soft};font-size:14px">{ic(SEARCH,18)} Search all four, Archive included</div>',
      when('is_para_proj',tag(t,'PARA · PROJECTS')+proj)+when('is_para_areas',tag(t,'PARA · AREAS')+areas)+when('is_para_res',tag(t,'PARA · RESOURCES')+res)+when('is_para_arch',tag(t,'PARA · ARCHIVE')+arc))

def horizons(t):
    def band(k,label,text):
        return f'<div style="border-bottom:1px solid rgba(255,255,255,.07)"><button onClick="{H("f_"+k)}" style="width:100%;border:0;background:transparent;display:flex;justify-content:space-between;padding:12px 0;font-size:15px"><span>{label}</span><span style="color:{t.soft}">{H("fa_"+k)}</span></button>'+when('fo_'+k,f'<div style="padding:0 0 12px">{soft(t,text,14)}</div>')+'</div>'
    def proj(n,sub,focus,stalled=False):
        s='<span style="font-size:12px;padding:3px 9px;border-radius:99px;background:rgba(255,180,90,.18);color:#FFD48A">Stalled</span>' if stalled else ''
        return f'<div onClick="{H("open_folder" if not stalled else "open_addnote")}" style="display:flex;align-items:center;gap:12px;padding:10px 0"><span style="font-size:18px;color:{t.ac if focus else t.soft}">{"★" if focus else "☆"}</span><div style="flex:1"><div style="font-size:16px">{n}</div>{soft(t,sub)}</div>{s}</div>'
    body=(card(t,row(f'<div style="flex:1"><div style="font-size:15px;font-weight:600">Weekly review</div>{soft(t,"Due today · last done 7 Dec")}</div><a href="Review.dc.html" style="padding:10px 16px;border-radius:99px;background:#66E3A4;color:#062014;font-size:14px;font-weight:600">Start</a>'))
      +tag(t,'GTD · HORIZONS')+band('h5','H5 · Purpose','Live calm, build things that help people.')+band('h4','H4 · Vision, 3 to 5 years','A small product of my own, a home with a garden.')+band('h3','H3 · Goals, 1 to 2 years','Ship Jarvis to friends. Run a 10 km.')
      +tag(t,'H2 · AREAS REVIEW')+''.join(f'<div style="display:flex;justify-content:space-between;padding:8px 0;font-size:15px"><span>{a}</span><span style="color:{t.soft};font-size:13px">{b}</span></div>' for a,b in [('Health','1 stalled · reviewed 7 Dec'),('Money','0 stalled · reviewed 7 Dec'),('Home','1 stalled · reviewed 30 Nov')])
      +tag(t,'H1 · PROJECTS · 3 OF 8 FOCUSED')+proj('Passport renewal','Next: fill the form',True)+proj('Balcony garden','No next action, waiting, or date',True,True)+proj('Kitchen repaint','Waiting for the painter',True)+proj('Learn to cook dal','Next: buy lentils',False)
      +tag(t,'GTD · SOMEDAY')+soft(t,'Weekend in the hills · Learn to make bread · Try pottery',14))
    return '',body

def sheets(t):
    def sh(n,head,body):
        return when('s_'+n,f'<button aria-label="Close" onClick="{H("close")}" style="position:absolute;inset:0;border:0;background:rgba(0,0,0,.55)"></button><div style="position:absolute;left:0;right:0;bottom:0;max-height:85%;overflow-y:auto;box-sizing:border-box;padding:12px 20px 24px;border-radius:28px 28px 0 0;background:{t.sheet};animation:up .3s cubic-bezier(.2,.9,.2,1);display:flex;flex-direction:column;gap:12px"><div style="width:40px;height:5px;border-radius:5px;background:rgba(255,255,255,.3);align-self:center"></div><div style="display:flex;align-items:center;gap:8px"><div style="flex:1;font-size:19px;font-weight:600">{head}</div>{rbtn(t,"Talk",MIC,"mic",t.ac,t.on,42)}{btn(t,"Close","close")}</div>{body}</div>')
    field=lambda a,b: f'<div style="display:flex;justify-content:space-between;padding:12px 16px;border-radius:16px;background:rgba(255,255,255,.08);font-size:15px"><span style="color:{t.soft}">{a}</span><span>{b}</span></div>'
    return (sh('chat','Jarvis',soft(t,'Passport form is the late one. Ten minutes before you leave?',15))
     +sh('capture',tag(t,'GTD · IN-TRAY')+'Capture',field('Say or type anything','')+row(btn(t,'Save to In-Tray','saved','go')))
     +sh('filter',tag(t,'GTD · NEXT ACTIONS')+'Filter',soft(t,'Time')+row(btn(t,'5 min','noop')+btn(t,'15 min','noop')+btn(t,'30 min','noop')+btn(t,'1 h+','noop'))+soft(t,'Energy')+row(btn(t,'Low','noop')+btn(t,'High','noop'))+soft(t,'Priority')+row(btn(t,'High','noop')+btn(t,'Any','noop'))+soft(t,'Project')+row(btn(t,'Passport renewal','noop')+btn(t,'Talk at the meetup','noop')+btn(t,'Any','noop'))+soft(t,'Actions without a value still show.'))
     +sh('move',tag(t,'PARA')+'Move to',row(btn(t,'Projects','moved','move')+btn(t,'Areas','moved','move')+btn(t,'Resources','moved','move')+btn(t,'Archive','open_extract','move'))+soft(t,'A project going to Archive first asks what to keep (Complete and extract).')+soft(t,'Gemini makes the move at the next hand-over; it shows here as pending now.'))
     +sh('notthis',tag(t,'GTD · NEXT ACTION')+'Not this one?',row(btn(t,'Make it smaller','saved','go')+btn(t,'Swap','saved')+btn(t,'Blocked','saved')+btn(t,'Move','open_date','move')))
     +sh('date','New date',row(btn(t,'Tomorrow, Tue 15','saved','move')+btn(t,'Friday 18','saved','move'))+field('Say or type','Friday 3pm')+row(btn(t,'Move to Fri 18 Dec, 15:00','saved','move')))
     +sh('appt',tag(t,'GTD · HARD LANDSCAPE')+'Dentist',soft(t,'Today 11:00 to 11:45 · leave at 10:30',14)+row(btn(t,'Move','open_date','move')+btn(t,'Cancel appointment','noop','drop')))
     +sh('extract',tag(t,'PARA · PROJECT')+'Complete and extract',soft(t,'Keep anything reusable before the folder goes to Archive.',14)+field('Form checklist (note)','to Resources')+field('Passport office link','to Areas · Home')+field('Call log (note)','leave in folder')+row(btn(t,'Archive the folder','moved','move'))+soft(t,'Queued for Gemini; shown here as pending.'))
     +sh('folder',tag(t,'PARA · PROJECT')+'Passport renewal',field('Form checklist','note')+field('Documents needed','note')+field('Passport office','link')+row(btn(t,'Add note','saved')+btn(t,'Add link','saved')+btn(t,'Complete and extract','open_extract','move'))+soft(t,'Folders hold notes and links. No folders inside folders.'))
     +sh('areafolder',tag(t,'PARA · AREA')+'Health',field('Standard','Sleep 7 h, walk daily')+field('Blood test results','note')+field('Doctor contacts','note')+row(btn(t,'Add note','saved')+btn(t,'Add link','saved')))
     +sh('addnote',tag(t,'PARA · PROJECT')+'Balcony garden',soft(t,'This project has no folder yet. Adding a note or link creates it.',14)+row(btn(t,'Add note','saved')+btn(t,'Add link','saved')))
     +sh('outcome',tag(t,'GTD · PROJECT')+'New project',field('Desired outcome','Garage cleared and sold'+'')+field('First next action','Photograph the bike')+soft(t,'A project needs a next action, a waiting-for or a date before it leaves the In-Tray.')+row(btn(t,'Save project','cleared','go'))))

LOGIC=r'''class Component extends DCLogic {
constructor(p){super(p);this.state=Object.assign({sw:{},sheet:'',done:{},talk:0,hidden:false,peek:false,step:0,idx:0,route:'',open:{},toast:'',fin:false},INIT);}
renderVals(){const s=this.state,set=o=>this.setState(o),v={};
Object.keys(G).forEach(g=>G[g].forEach(k=>{const on=(s.sw[g]||G[g][0])===k;v['is_'+g+'_'+k]=on;v['go_'+g+'_'+k]=()=>set({sw:Object.assign({},s.sw,{[g]:k})});v['on_'+g+'_'+k]=on?'background:'+AC+';color:'+ON:'color:inherit';}));
SH.forEach(n=>{v['s_'+n]=s.sheet===n;v['open_'+n]=()=>set({sheet:n});});
TK.forEach(k=>{const d=!!s.done[k];v['t_'+k]=()=>set({done:Object.assign({},s.done,{[k]:!d}),toast:d?'':'Done',last:{done:s.done}});v['d_'+k]=d?'background:'+AC+';box-shadow:0 0 16px 5px '+AC:'';v['m_'+k]=d?'✓':'';v['n_'+k]=d?'text-decoration:line-through;opacity:.55':'';});
FO.forEach(k=>{const o=!!s.open[k];v['f_'+k]=()=>set({open:Object.assign({},s.open,{[k]:!o})});v['fo_'+k]=o;v['fa_'+k]=o?'–':'+';});
const n=ITEMS.length,i=Math.min(s.idx,n);
Object.assign(v,{noop:()=>{},close:()=>set({sheet:''}),saved:()=>set({sheet:'',toast:'Saved',last:{}}),moved:()=>set({sheet:'',toast:'Queued for Gemini',last:{}}),reset:()=>set({done:{},toast:'Reset',last:{done:s.done}}),
undo:()=>set(Object.assign({toast:''},s.last||{})),toast:!!s.toast,toastText:s.toast,start:()=>set({toast:'Started',last:{}}),unsched:()=>set({toast:'Moved to Next actions, date removed',last:{}}),pf:()=>set({toast:'Showing one project',last:{}}),
mic:()=>set({talk:(s.talk+1)%3}),live:s.talk>0,why:s.talk===1?'LISTENING':s.talk===2?'JARVIS':'NEXT ACTION · DESK',line1:s.talk===1?'Listening…':s.talk===2?'Ten minutes. Now or after?':(s.hidden?'Task':'Fill the passport form'),
stealth:()=>set({hidden:!s.hidden}),peek:()=>set({peek:!s.peek}),peeking:s.peek,ui:s.peek?'opacity:0;pointer-events:none':'',scrim:s.peek?'opacity:0':'',personaStyle:s.hidden?'display:none':'display:flex',
yes:()=>set({route:'yes'}),no:()=>set({route:'no'}),ask:i<n&&s.route==='',isYes:i<n&&s.route==='yes',isNo:i<n&&s.route==='no',
cleared:()=>set({idx:s.idx+1,route:'',sheet:'',toast:'Clarified',last:{idx:s.idx}}),item:ITEMS[i]||'',counter:(i+1)+' of '+n,trayEmpty:i>=n,trayLeft:i<n,
next:()=>set({step:Math.min(s.step+1,2)}),back:()=>set({step:Math.max(s.step-1,0)}),finish:()=>set({fin:true}),fin:s.fin,notFin:!s.fin,notLast:s.step<2,last2:s.step===2});
[0,1,2].forEach(k=>{v['st_'+k]=s.step===k&&!s.fin;v['bar_'+k]=s.step>=k?'background:'+AC:'background:rgba(255,255,255,.15)';});
return v;}}'''

def page(t,name,w,h,body):
    peek=''
    if t.mj: peek=when('peeking',f'<div style="position:absolute;left:0;right:0;bottom:30px;display:flex;flex-direction:column;align-items:center;gap:10px"><div style="font-size:13px;color:{t.soft}">Jarvis coach line, not a quote</div>{row(btn(t,"Back","peek")+btn(t,"Sources","noop")+rbtn(t,"Talk",MIC,"mic",t.ac,t.on,46))}</div>')
    logic=f"const AC='{t.ac}',ON='{t.on}',INIT={{}},G={json.dumps(GROUPS)},SH={json.dumps(SHEETS)},TK={json.dumps(TICKS)},FO={json.dumps(FOLDS)},ITEMS={json.dumps(['Garage stuff, sell the old bike?','Ask Ravi about the invoice','Idea: weekend in the hills','Mum birthday gift'])};\n"+LOGIC
    (P/name).write_text(f'''<!doctype html>
<html lang="en"><head><meta charset="utf-8"><title>{name.split('.')[0]}</title><script src="./support.js"></script></head><body><x-dc>
<helmet><link href="https://fonts.googleapis.com/css2?family=Sora:wght@300;400;600&display=swap" rel="stylesheet"><style>{css(t)}</style></helmet>
<div style="position:relative;width:{w}px;height:{h}px;overflow:hidden;font-family:'Sora',sans-serif;background:{t.bg};color:{t.fg}">
<div aria-hidden="true" style="position:absolute;inset:0;overflow:hidden">{world(t,w,h)}</div>{persona(t)}{scrim(t,w)}
<div style="position:absolute;inset:0;transition:opacity .4s;{H("ui")}">{body}</div>{peek}{sheets(t)}
</div></x-dc>
<script type="text/x-dc" data-dc-script data-props='{{"$preview":{{"width":{w},"height":{h}}}}}'>
{logic}
</script></body></html>''')

def peekbtn(t): return btn(t,'peek ›','peek','soft','min-height:34px;padding:0 12px;font-size:13px;align-self:flex-end') if t.mj else ''
def phone(t,file,cur,title,sub,fixed,content):
    b=(f'<div style="height:100%;box-sizing:border-box;padding:20px 16px 10px;display:flex;flex-direction:column;gap:10px">{topbar(t,title,sub)}{peekbtn(t)}{fixed}'
       f'<div style="flex:1;min-height:0;overflow-y:auto;scrollbar-width:none;display:flex;flex-direction:column;gap:14px">{content}</div>{strip(t)}{tabs(t,cur)}</div>')
    page(t,file,390,844,b)

def intray(t):
    route=lambda l,k='soft',c='cleared': btn(t,l,c,k)
    card_=f'<div style="padding:26px 22px;border-radius:28px;background:{t.card};font-size:24px;font-weight:300;line-height:1.3">{H("item")}</div>'
    clarify=(when('trayLeft',f'<div style="font-size:13px;color:{t.soft}">{H("counter")}</div>'+card_)
      +when('ask',f'<div style="font-size:18px">Is it actionable?</div>'+row(btn(t,'Yes','yes','go')+btn(t,'No','no')))
      +when('isYes',row(tag(t,'YES · WHAT IS THE NEXT STEP')+'<div style="flex:1"></div>'+btn(t,'Not actionable','no','soft','min-height:34px;font-size:13px'))+row(route('Do now · 2 min','go')+route('Next action','move')+route('Calendar','move','open_date')+route('Waiting for','move')+btn(t,'Project','open_outcome','move')))
      +when('isNo',row(tag(t,'NO · WHERE DOES IT GO')+'<div style="flex:1"></div>'+btn(t,'Actionable','yes','soft','min-height:34px;font-size:13px'))+row(route('Someday')+route('Defer to date','move','open_date')+route('Trash','drop'))+tag(t,'REFERENCE · FILE TO PARA')+row(route('Project support','soft','moved')+route('Area','soft','moved')+route('Resource','soft','moved')+route('Archive','soft','moved')))
      +when('trayEmpty',f'<div style="text-align:center;padding-top:60px"><div style="font-size:40px;color:{t.ac}">0</div><div style="font-size:20px">In-Tray is clear</div>{soft(t,"Everything has a place.",14)}</div>'))
    sync=''.join(f'<div style="display:flex;justify-content:space-between;padding:12px 0;border-bottom:1px solid rgba(255,255,255,.07);font-size:15px"><span>{a}</span><span style="color:{t.soft};font-size:13px">{b}</span></div>' for a,b in [('Move Kitchen repaint to Archive','PARA move'),('Talk from this morning','to file'),('Mark Health reviewed','PARA')])+row(btn(t,'Hand over to Gemini','noop','move'))
    b=(f'<div style="height:100%;box-sizing:border-box;padding:20px 18px 14px;display:flex;flex-direction:column;gap:16px">'
       f'<div style="display:flex;align-items:center;gap:8px"><div style="flex:1">{tag(t,"GTD · IN-TRAY")}<div style="font-size:26px;font-weight:600">Clarify</div></div><a href="Calendar{t.suf}.dc.html" style="padding:10px 16px;border-radius:99px;background:rgba(255,255,255,.13);font-size:14px;font-weight:600">Close</a></div>'
       +seg(t,'tray',['Clarify','Waiting to sync 3'])+f'<div style="flex:1;display:flex;flex-direction:column;gap:18px;justify-content:center">'+when('is_tray_clarify',clarify)+when('is_tray_sync',sync)+'</div>'+strip(t,True)+'</div>')
    page(t,f'InTray{t.suf}.dc.html',390,844,b)

def review(t):
    bar='<div style="display:flex;gap:6px">'+''.join(f'<div style="flex:1"><div style="height:5px;border-radius:5px;{H("bar_"+str(i))}"></div><div style="font-size:12px;margin-top:6px;color:{t.soft}">{n}</div></div>' for i,n in enumerate(['1 Get Clear','2 Get Current','3 Get Creative']))+'</div>'
    s0=(tag(t,'MIND SWEEP')+f'<div style="font-size:20px">What else is on your mind?</div><div style="min-height:90px;padding:14px;border-radius:18px;background:rgba(255,255,255,.08);color:{t.soft};font-size:14px">Type or say it. Each line goes to the In-Tray.</div>'
        +card(t,row(f'<div style="flex:1;font-size:15px">In-Tray · 4 to clarify</div><a href="InTray{t.suf}.dc.html" style="padding:10px 16px;border-radius:99px;background:rgba(255,255,255,.13);font-size:14px">Clarify</a>')))
    li=lambda a,b: f'<div style="display:flex;justify-content:space-between;padding:9px 0;border-bottom:1px solid rgba(255,255,255,.07);font-size:15px"><span>{a}</span><span style="color:{t.soft};font-size:13px">{b}</span></div>'
    s1=(tag(t,'CALENDAR · PAST 2 WEEKS, NEXT 4')+li('Missed: Renew passport','Thu 10')+li('Coming: Flight AI 142','Fri 18')+tag(t,'WAITING FOR')+li('Invoice from the plumber','9 days')+tag(t,'PROJECTS')+li('Balcony garden','Stalled')+li('Passport renewal','1 next action'))
    s2=(tag(t,'SOMEDAY')+li('Weekend in the hills','keep?')+li('Learn to make bread','keep?')+tag(t,'CONCLUSIONS')
        +card(t,f'<div style="font-size:15px">Passport keeps slipping</div>{soft(t,"Moved 3 times in 2 weeks")}'+row(btn(t,'Accept','noop','go')+btn(t,'Reject','noop'))))
    fin=f'<div style="text-align:center;padding-top:80px"><div style="font-size:22px">Review done</div>{soft(t,"Your system is current. Next one Sun 21.",14)}</div>'
    b=(f'<div style="height:100%;box-sizing:border-box;padding:20px 18px 14px;display:flex;flex-direction:column;gap:16px">'
       f'<div style="display:flex;align-items:center"><div style="flex:1">{tag(t,"GTD · WEEKLY REVIEW")}<div style="font-size:26px;font-weight:600">Weekly review</div></div><a href="Horizons{t.suf}.dc.html" style="padding:10px 16px;border-radius:99px;background:rgba(255,255,255,.13);font-size:14px;font-weight:600">Later</a></div>'
       +bar+f'<div style="flex:1;min-height:0;overflow-y:auto;scrollbar-width:none;display:flex;flex-direction:column;gap:12px">'+when('st_0',s0)+when('st_1',s1)+when('st_2',s2)+when('fin',fin)+'</div>'
       +when('st_0',f'<div style="font-size:13px;color:#FFD48A">In-Tray is not at 0 yet. Clarify first, or continue anyway.</div>')+when('notFin',row(btn(t,'Back','back')+'<div style="flex:1"></div>'+when('st_0',btn(t,'Continue anyway','next'))+when('st_1',btn(t,'Next step','next','go'))+when('last2',btn(t,'Finish','finish','go'))))+strip(t,True)+'</div>')
    page(t,f'Review{t.suf}.dc.html',390,844,b)

def unfolded(t):
    cf,cc=calendar(t); cf=tag(t,'MON 14 DEC')+cf; ef,ec=engage(t); pf,pc=para(t); hf,hc=horizons(t)
    col=lambda f,c: f'<div style="flex:1;min-width:0;display:flex;flex-direction:column;gap:12px;min-height:0">{f}<div style="flex:1;min-height:0;overflow-y:auto;scrollbar-width:none;display:flex;flex-direction:column;gap:14px">{c}</div></div>'
    top=(f'<div style="display:flex;align-items:center;gap:10px">{seg(t,"fold",["Do","Plan"])}<div style="flex:1"></div>'
         f'<a href="InTray{t.suf}.dc.html" style="padding:10px 14px;border-radius:99px;background:{t.ac};color:{t.on};font-size:13px;font-weight:600">In-Tray 4</a>{rbtn(t,"Search",SEARCH,"noop")}{rbtn(t,"Stealth",EYE,"stealth")}{rbtn(t,"Settings",GEAR,"noop")}</div>')
    b=(f'<div style="height:100%;box-sizing:border-box;padding:20px 24px 12px;display:flex;flex-direction:column;gap:12px">{top}'
       +when('is_fold_do',f'<div style="flex:1;min-height:0;height:600px;display:flex;gap:28px">{col(cf,cc)}{col(ef,ec)}</div>')
       +when('is_fold_plan',f'<div style="flex:1;min-height:0;height:600px;display:flex;gap:28px">{col(pf,pc)}{col(hf,hc)}</div>')
       +f'<div style="display:flex;justify-content:flex-end"><div style="width:380px">'+when('is_fold_do',strip(t))+when('is_fold_plan',strip(t,True))+'</div></div></div>')
    page(t,f'Unfolded{t.suf}.dc.html',840,820,b)

boards={};order=[]
def add(f,x,y,w,h,title): boards[f]={"x":x,"y":y,"w":w,"h":h,"title":title,"page":"v2","is_interactive":True}; order.append(f)
for r,mj in enumerate([False,True]):
    t=T(mj); y=r*1000; tg='MJ · ' if mj else ''
    for j,(f,cur,title,sub,fn) in enumerate([('Calendar','Calendar','Calendar','Mon 14 Dec',calendar),('Engage','Engage','Engage','What you can do now',engage),('Para','PARA','PARA','Where things live',para),('Horizons','Horizons','Horizons','Why, and keeping it true',horizons)]):
        fx,ct=fn(t); phone(t,f'{f}{t.suf}.dc.html',cur,title,sub,fx,ct); add(f'{f}{t.suf}.dc.html',j*450,y,390,844,tg+title)
    intray(t); add(f'InTray{t.suf}.dc.html',4*450,y,390,844,tg+'In-Tray')
    review(t); add(f'Review{t.suf}.dc.html',5*450,y,390,844,tg+'Weekly review')
    unfolded(t); add(f'Unfolded{t.suf}.dc.html',6*450,y,840,820,tg+'Unfolded')
old=json.loads(open('../dc/project/canvas.json').read())
old['boards'].update(boards)
old.setdefault('pages',[])
pages=old['pages']
if isinstance(pages,list) and not any((p.get('id') if isinstance(p,dict) else p)=='v2' for p in pages):
    tmpl=pages[-1] if pages and isinstance(pages[-1],dict) else None
    pages.append(dict(tmpl,id='v2',title='v2 · four tabs') if tmpl else {'id':'v2','title':'v2 · four tabs'})
old['order']=[o for o in old['order'] if o not in boards]+order
(P/'canvas.json').write_text(json.dumps(old,indent=1))
print(len(boards),'boards')
