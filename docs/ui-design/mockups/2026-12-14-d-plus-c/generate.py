import json, pathlib
P=pathlib.Path('project')
def ic(d,s=20): return f'<svg width="{s}" height="{s}" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">{d}</svg>'
SEARCH='<circle cx="11" cy="11" r="6.5"/><path d="M16 16l4 4"/>'
EYE='<path d="M2.5 12S6 6 12 6s9.5 6 9.5 6-3.5 6-9.5 6-9.5-6-9.5-6z"/><circle cx="12" cy="12" r="2.6"/>'
MIC='<rect x="9" y="3.5" width="6" height="11" rx="3"/><path d="M5.5 11.5a6.5 6.5 0 0013 0M12 18v3"/>'
PLUS='<path d="M12 5v14M5 12h14"/>'
GEAR='<circle cx="12" cy="12" r="3"/><path d="M12 3v3M12 18v3M3 12h3M18 12h3M5.6 5.6l2.1 2.1M16.3 16.3l2.1 2.1M18.4 5.6l-2.1 2.1M7.7 16.3l-2.1 2.1"/>'

class T:  # theme
    def __init__(s,mj):
        s.mj=mj; s.suf='MJ' if mj else ''
        if mj: s.bg='linear-gradient(#0B0705,#150D08 60%,#060403)'; s.ac='#F2C45A'; s.ac2='#FFE9B0'; s.on='#241600'; s.soft='#D9C7A4'; s.fg='#FFF7E8'; s.card='rgba(28,18,8,.80)'; s.sheet='#1C1309'
        else: s.bg='linear-gradient(#050A1E,#101C44 62%,#0B1430)'; s.ac='#9FF0D0'; s.ac2='#CFE8FF'; s.on='#05231A'; s.soft='#B7C3E8'; s.fg='#F0F4FF'; s.card='rgba(12,22,52,.78)'; s.sheet='#111C40'

def css(t):
    return ('body{margin:0}button{cursor:pointer;font-family:inherit;color:inherit}a{color:inherit;text-decoration:none}a:hover{color:inherit}'
    '@keyframes aur{from{transform:translateX(-40px) skewX(-18deg) scaleY(.8)}to{transform:translateX(60px) skewX(20deg) scaleY(1.4)}}@keyframes tw{from{opacity:.15}to{opacity:.9}}'
    '@keyframes beam{from{transform:rotate(-19deg)}to{transform:rotate(19deg)}}@keyframes dust{to{transform:translateY(-520px);opacity:0}}'
    '@keyframes eq{from{transform:scaleY(.25)}to{transform:scaleY(1)}}@keyframes pulse{0%{transform:scale(1);opacity:.6}100%{transform:scale(2);opacity:0}}'
    '@keyframes burst{0%{transform:scale(.1);opacity:1}100%{transform:scale(9);opacity:0}}@keyframes up{from{transform:translateY(100%)}to{transform:translateY(0)}}'
    '@keyframes arrive{from{opacity:.15}to{opacity:1}}@media (prefers-reduced-motion:reduce){*{animation:none!important;transition:none!important}}')

def span(st): return f'<span style="position:absolute;display:block;{st}"></span>'
def world(t,w,h):
    dust=''.join(span(f'left:{(i*83)%w}px;top:{h-40-(i*37)%260}px;width:{2+i%3}px;height:{2+i%3}px;border-radius:50%;background:{t.ac2};animation:dust {7+i%6}s linear {-(i%7)}s infinite') for i in range(18))
    if not t.mj:
        rib=''.join(span(f'left:{x}px;top:{y}px;width:{int(w*.95)}px;height:{hh}px;border-radius:50%;background:{c};filter:blur(34px);animation:aur {d}s ease-in-out {-o}s infinite alternate') for x,y,hh,c,d,o in [(-80,20,130,'rgba(64,220,170,.55)',7,0),(int(w*.25),110,120,'rgba(130,110,255,.5)',9,3),(-40,230,100,'rgba(60,170,255,.42)',8,5)])
        stars=''.join(span(f'left:{(i*97)%w}px;top:{(i*53)%int(h*.55)}px;width:2px;height:2px;border-radius:50%;background:#fff;animation:tw {2+i%4}s ease-in-out {-(i%5)}s infinite alternate') for i in range(30))
        peaks=f'<svg style="position:absolute;left:0;bottom:0" width="{w}" height="260" viewBox="0 0 390 260" preserveAspectRatio="none"><path d="M0 130L60 60L105 110L185 10L250 95L305 45L390 135V260H0z" fill="rgba(8,15,38,.85)"/></svg>'
        return stars+rib+peaks+dust
    beams=''.join(span(f'left:{int(w*x)-70}px;top:-60px;width:140px;height:{h}px;transform-origin:50% 0;clip-path:polygon(44% 0,56% 0,100% 100%,0 100%);background:linear-gradient({c},rgba(0,0,0,0));animation:beam {d}s ease-in-out {-o}s infinite alternate') for x,c,d,o in [(.15,'rgba(255,214,120,.55)',6,0),(.5,'rgba(255,240,205,.38)',8,3),(.85,'rgba(255,196,90,.55)',7,5)])
    floor=span(f'left:-60px;bottom:90px;width:{w+120}px;height:120px;border-radius:50%;background:radial-gradient(closest-side,rgba(255,210,110,.45),rgba(255,210,110,0))')
    return beams+floor+dust

def persona(t):
    if not t.mj: return ''
    return ('<div data-picture-slot style="position:absolute;inset:0;background:radial-gradient(60% 40% at 50% 34%,rgba(255,220,140,.20),rgba(0,0,0,0));display:flex;justify-content:flex-end;align-items:flex-start;padding-top:120px;box-sizing:border-box;{{ personaStyle }}">'
      '<svg width="300" height="520" viewBox="0 0 300 520" aria-hidden="true" style="margin-right:-40px;filter:drop-shadow(0 0 18px rgba(255,205,100,.9))"><ellipse cx="150" cy="80" rx="46" ry="54" fill="#8A6420"/><path d="M96 56h108l-14-34h-80z" fill="#D9A83E"/><path d="M62 190c20-44 60-52 88-52s68 8 88 52l26 130-30 8-26-90-6 130 24 150h-42l-34-130-34 130H74l24-150-6-130-26 90-30-8z" fill="#8A6420"/></svg></div>')

def scrim(t,w):
    if not t.mj: return '<div style="position:absolute;inset:0;pointer-events:none;background:linear-gradient(rgba(5,10,30,.05),rgba(5,10,30,.45) 45%,rgba(5,10,30,.6))"></div>'
    return '<div style="position:absolute;inset:0;pointer-events:none;background:linear-gradient(rgba(5,3,2,.15),rgba(5,3,2,.45) 40%,rgba(5,3,2,.78));transition:opacity .9s;{{ scrim }}"></div>'

def btn(t,label,click,kind='soft',extra=''):
    look={'go':'background:#66E3A4;color:#062014','move':'background:#2A3F6B;color:#DCEBFF','drop':'background:#5A2420;color:#FFDAD3','soft':f'background:rgba(255,255,255,.13);color:{t.fg}'}[kind]
    return f'<button onClick="{{{{ {click} }}}}" style="min-height:44px;padding:0 17px;border-radius:99px;border:0;font-size:14px;font-weight:600;{look};{extra}">{label}</button>'
def rbtn(t,label,d,click,bg='rgba(255,255,255,.11)',fg=None,size=44):
    return f'<button aria-label="{label}" onClick="{{{{ {click} }}}}" style="width:{size}px;height:{size}px;flex:none;border-radius:50%;border:0;background:{bg};color:{fg or t.fg};display:flex;align-items:center;justify-content:center">{ic(d)}</button>'
NAMES={}
def N(x):  # a title: Stealth shows "Task"
    k=NAMES.setdefault(x,f'k{len(NAMES)}'); return f'{{{{ n.{k} }}}}'
def D(x):  # a detail: Stealth hides it
    k=NAMES.setdefault('\x00'+x,f'k{len(NAMES)}'); return f'{{{{ n.{k} }}}}'
def row(a): return '<div style="display:flex;gap:8px;flex-wrap:wrap">'+a+'</div>'
def note(t,x,size=13): return f'<div style="font-size:{size}px;line-height:1.45;color:{t.soft}">{x}</div>'
def card(t,head_,inner,border=''): return f'<div style="padding:14px 16px;border-radius:24px;background:{t.card};display:flex;flex-direction:column;gap:10px;{border}"><div style="font-size:13px;color:{t.ac};font-weight:600">{head_}</div>{inner}</div>'

def topbar(t,ttl,sub):
    return (f'<div style="display:flex;align-items:center;gap:8px"><div style="flex:1;min-width:0"><div style="font-size:26px;font-weight:600">{ttl}</div><div style="font-size:13px;color:{t.soft};white-space:nowrap">{sub}</div></div>'
      f'<sc-if value="{{{{ hasQueue }}}}">{btn(t,"{{ queued }}","openQueue","soft","padding:0 12px;font-size:13px")}</sc-if>{rbtn(t,"Search",SEARCH,"noop")}{rbtn(t,"Hide titles",EYE,"stealth")}{rbtn(t,"Settings",GEAR,"noop")}</div>')

def strip(t):
    bars=''.join(f'<span style="width:3px;height:20px;border-radius:3px;background:{t.ac};animation:eq {.35+i%4*.12:.2f}s ease-in-out {-i*.11:.2f}s infinite alternate"></span>' for i in range(6))
    one='display:block;white-space:nowrap;overflow:hidden;text-overflow:ellipsis'
    return (f'<sc-if value="{{{{ toast }}}}"><div style="display:flex;align-items:center;gap:10px;align-self:center;padding:2px 6px 2px 18px;border-radius:99px;background:#1F2536;font-size:14px">{{{{ toastText }}}}{btn(t,"Undo","undo")}</div></sc-if>'
     f'<div style="padding:8px;border-radius:30px;background:{t.card};border:1px solid rgba(255,255,255,.14);display:flex;flex-direction:column;gap:6px">'
     f'<div style="display:flex;align-items:center;gap:8px"><button onClick="{{{{ openChat }}}}" style="flex:1;min-width:0;min-height:48px;text-align:left;border:0;background:transparent;padding:0 6px 0 12px"><span style="{one};font-size:15px;font-weight:600">{{{{ line1 }}}}</span><span style="{one};font-size:13px;color:{t.soft};margin-top:2px">{{{{ line2 }}}}</span></button>'
     f'<sc-if value="{{{{ live }}}}"><div aria-hidden="true" style="display:flex;gap:3px;align-items:center">{bars}</div></sc-if>'
     f'{rbtn(t,"Talk to Jarvis",MIC,"mic",t.ac,t.on,50)}{rbtn(t,"Quick capture",PLUS,"openCapture")}</div>'
     f'<sc-if value="{{{{ asking }}}}">'+row(btn(t,'Yes, speak','yes','go')+btn(t,'No','no'))+'</sc-if>'
     f'<sc-if value="{{{{ offering }}}}">'+row(btn(t,'Start','start','go')+btn(t,'Not this','openNot'))+'</sc-if></div>')

def tabs(t,cur):
    out=''
    for n in ['Calendar','Lists','Areas']:
        on=n==cur
        out+=f'<a href="{n}{t.suf}.dc.html" style="display:flex;align-items:center;min-height:44px;padding:0 22px;border-radius:99px;font-size:14px;font-weight:600;background:{t.fg if on else "transparent"};color:{"#0B0F1E" if on else t.soft}">{n}</a>'
    return f'<div style="display:flex;justify-content:center;gap:6px">{out}</div>'

def week(t):
    days=''.join(f'<div style="display:flex;flex-direction:column;align-items:center;gap:2px;width:36px;padding:6px 0;border-radius:18px;{f"background:{t.fg};color:#0B0F1E" if i==0 else f"color:{t.soft}"}"><span style="font-size:13px">{d}</span><span style="font-size:15px;font-weight:600">{14+i}</span></div>' for i,d in enumerate('Mon Tue Wed Thu Fri Sat'.split()))
    return f'<div style="display:flex;justify-content:space-between;align-items:center">{days}{btn(t,"More ›","openJump","soft","padding:0 12px;font-size:13px")}</div>'

def stagetap(t,h=86):
    return f'<sc-if value="{{{{ stageOn }}}}"><button onClick="{{{{ peek }}}}" aria-label="Peek at the stage" style="width:84px;height:{h}px;flex:none;border:0;background:transparent;color:{t.ac};font-size:13px;display:flex;align-items:flex-end;justify-content:center">peek ›</button></sc-if>' if t.mj else ''
def hero(t):
    return ('<div style="display:flex;gap:6px;align-items:flex-end"><div style="flex:1;min-width:0">'
      +f'<sc-if value="{{{{ full }}}}"><div style="padding:2px 0"><div style="font-size:14px;color:{t.ac}">Next, in 40 minutes</div><div style="font-size:38px;font-weight:300;line-height:1.1;margin-top:4px">{N("Dentist at eleven")}</div><div style="font-size:14px;color:{t.soft};margin-top:4px">{D("Leave at 10:30")}</div></div></sc-if>'
      f'<sc-if value="{{{{ compact }}}}"><button onClick="{{{{ expand }}}}" style="min-height:44px;padding:0 16px;border-radius:99px;border:0;background:{t.card};text-align:left;font-size:14px"><span style="color:{t.ac};font-weight:600">11:00</span> {N("Dentist, leave at 10:30")}</button></sc-if></div>'+stagetap(t)+'</div>')

def tick(t,k,name): return f'<button aria-label="Mark {name} done" onClick="{{{{ {k}.tick }}}}" style="width:34px;height:34px;flex:none;border-radius:50%;border:2px solid {t.ac};background:{t.sheet};color:{t.on};font-size:16px;font-weight:700;{{{{ {k}.dot }}}}">{{{{ {k}.mark }}}}</button>'
def appt(t,when,name,sheet='openAppt'):
    return (f'<div style="display:flex;gap:16px"><div aria-hidden="true" style="width:34px;flex:none;display:flex;justify-content:center;padding-top:6px"><span style="width:14px;height:14px;border-radius:4px;background:#8FB8FF;transform:rotate(45deg)"></span></div>'
      f'<div><div style="font-size:13px;color:{t.soft}">{when}</div><button onClick="{{{{ {sheet} }}}}" style="border:0;background:transparent;padding:3px 0;font-size:18px;text-align:left">{N(name)}</button></div></div>')
def act(t,k,when,name,extra=''):
    return (f'<div style="display:flex;gap:16px">{tick(t,k,name)}<div style="min-width:0"><div style="font-size:13px;color:{t.soft}">{when}</div><button onClick="{{{{ openItem }}}}" style="display:block;border:0;background:transparent;padding:3px 0;text-align:left;font-size:18px;{{{{ {k}.name }}}}">{N(name)}</button>{extra}</div></div>')

def path(t,extras=True):
    late=('<sc-if value="{{ kept }}">'+act(t,'a','<span style="color:#FFB4A6">Missed Thursday</span>','Renew passport',
        f'<sc-if value="{{{{ focused }}}}"><div style="font-size:13px;color:{t.ac}">In focus</div></sc-if><div style="display:flex;gap:8px;margin-top:6px"><sc-if value="{{{{ unfocused }}}}">'+btn(t,'Do now','focus','go')+'</sc-if>'+btn(t,'New date','openDate','move')+btn(t,'Drop','openDrop','drop')+'</div>')
        +f'<button onClick="{{{{ openOver }}}}" style="align-self:flex-start;margin-left:50px;min-height:44px;padding:0 14px;border-radius:99px;border:0;background:#4A2A2A;color:#FFD5CC;font-size:13px">2 more overdue</button></sc-if>')
    review=f'<div style="display:flex;align-items:center;gap:10px;padding:8px 8px 8px 16px;border-radius:99px;background:{t.card};font-size:14px"><span style="flex:1">Weekly review is due</span>{btn(t,"Start","openReview","go")}</div>' if extras else ''
    return ('<div style="display:flex;flex-direction:column;gap:18px">'+review+late
      +appt(t,D('11:00 to 11:45 · leave at 10:30'),'Dentist')+f'<div style="margin-left:50px;font-size:13px;color:{t.soft}">Free for two hours</div>'
      +appt(t,D('14:00 to 15:00 · Weekly'),'Design review')+f'<div style="margin-left:50px;font-size:13px;color:{t.soft}">Free after 15:00</div>'
      +f'<div style="font-size:13px;color:{t.ac};font-weight:600">Due today, any time</div>'+act(t,'d',D('Money'),'Pay the water bill')+'</div>')

def li(t,k,name,sub,nt=True):
    return (f'<div style="display:flex;align-items:center;gap:12px">{tick(t,k,name)}<button onClick="{{{{ openItem }}}}" style="flex:1;min-width:0;border:0;background:transparent;text-align:left;padding:2px 0"><span style="display:block;font-size:16px;{{{{ {k}.name }}}}">{N(name)}</span><span style="display:block;font-size:13px;color:{t.soft}">{D(sub) if sub else ""}</span></button>'
      +(btn(t,'Not this','openNot','soft','padding:0 12px;font-size:13px') if nt else '')+'</div>')
def chips(t):
    return '<div style="display:flex;gap:8px;overflow-x:auto;flex:none;scrollbar-width:none">'+''.join(f'<button onClick="{{{{ go_{k} }}}}" style="flex:none;min-height:44px;padding:0 15px;border-radius:99px;border:0;background:rgba(255,255,255,.13);font-size:13px;font-weight:600;{{{{ on_{k} }}}}">{n}</button>' for k,n in [('next','Next'),('inbox','Inbox 3'),('projects','Projects'),('waiting','Waiting'),('someday','Someday'),('check','Checklists')])+'</div>'
def lists_body(t):
    sec=lambda k,inner: f'<sc-if value="{{{{ is_{k} }}}}"><div style="display:flex;flex-direction:column;gap:12px">{inner}</div></sc-if>'
    pl=lambda a,b: f'<button onClick="{{{{ openItem }}}}" style="border:0;background:transparent;text-align:left;padding:5px 0"><span style="display:block;font-size:16px">{N(a)}</span><span style="display:block;font-size:13px;color:{t.soft}">{D(b) if b else ""}</span></button>'
    return (sec('next',card(t,'desk',li(t,'b','Fill the passport form','Home admin'))+card(t,'home',li(t,'c','Water the plants','Home'))+card(t,'calls',li(t,'e','Call the bank','Money'))+card(t,'anywhere',li(t,'f','Choose a gift','Family')))
      +sec('inbox',card(t,'To sort',pl('Idea about the garden wall','Captured by voice')+pl('Ask about the invoice','Typed')+pl('Gift for Saturday','Typed')))
      +sec('projects',card(t,'Active, 3 of 8',pl('Passport renewal','2 open')+pl('Balcony garden','No next action')+pl('Kitchen repaint','4 open')))
      +sec('waiting',card(t,'Waiting for',pl('Invoice from the plumber','9 days')+pl('Quote from the painter','2 days')))
      +sec('someday',card(t,'Someday',pl('Learn to make bread','')+pl('Weekend in the hills','')))
      +sec('check',card(t,'Leaving the house',li(t,'g','Keys and wallet','',False)+li(t,'h','Charger','',False)+li(t,'i','Water bottle','',False)+'<div>'+btn(t,'Uncheck all','uncheck','move')+'</div>'))
      +card(t,'More',row(btn(t,'Journal','noop')+btn(t,'Reference notes','noop')+btn(t,'Weekly review','openReview')+btn(t,'Hand over to Gemini','openQueue','move'))))
def areas_body(t):
    def ar(c,n,why): return f'<button onClick="{{{{ openArea }}}}" style="display:flex;align-items:center;gap:14px;padding:16px 18px;border-radius:24px;border:0;background:{t.card};text-align:left;flex:none"><span aria-hidden="true" style="width:14px;height:14px;flex:none;border-radius:50%;background:{c};box-shadow:0 0 12px 3px {c}"></span><span><span style="display:block;font-size:18px">{N(n)}</span><span style="display:block;font-size:13px;color:{t.soft};margin-top:2px">{D(why)}</span></span></button>'
    return (ar('#FF8A7A','Home admin','Red · 1 missed hard deadline')+ar('#FFC861','Health','Amber · nothing changed for 14 days')+ar('#7BE3A6','Work','Green · 3 active projects')+ar('#7BE3A6','Family','Green · quiet is fine')
      +row(btn(t,'Resources','noop')+btn(t,'Archive','noop')))

def sheets(t):
    mic=rbtn(t,"Talk to Jarvis from here",MIC,"mic",t.ac,t.on,44)
    def sh(flag,head_,body):
        return (f'<sc-if value="{{{{ {flag} }}}}"><button aria-label="Close sheet" onClick="{{{{ close }}}}" style="position:absolute;inset:0;border:0;background:rgba(0,0,0,.55)"></button>'
          f'<div style="position:absolute;left:0;right:0;bottom:0;max-height:88%;overflow-y:auto;box-sizing:border-box;padding:12px 20px 24px;border-radius:30px 30px 0 0;background:{t.sheet};border-top:1px solid rgba(255,255,255,.18);animation:up .3s cubic-bezier(.2,.9,.2,1);display:flex;flex-direction:column;gap:12px">'
          f'<div style="width:42px;height:5px;border-radius:5px;background:rgba(255,255,255,.3);align-self:center;flex:none"></div><div style="display:flex;align-items:center;gap:8px"><div style="flex:1;font-size:19px;font-weight:600">{head_}</div>{mic}{btn(t,"Close","close")}</div>{body}</div></sc-if>')
    field=lambda l,v: f'<div style="display:flex;justify-content:space-between;gap:10px;padding:12px 16px;border-radius:16px;background:rgba(255,255,255,.08);font-size:15px"><span style="color:{t.soft}">{l}</span><span>{v}</span></div>'
    said=lambda x,me=False: f'<div style="align-self:{"flex-end" if me else "flex-start"};max-width:82%;padding:11px 15px;border-radius:20px;background:rgba(255,255,255,{.15 if me else .08});font-size:15px">{x}</div>'
    concl=lambda a,b: f'<div style="padding:12px 14px;border-radius:18px;background:rgba(255,255,255,.07);display:flex;flex-direction:column;gap:8px"><div style="font-size:15px">{N(a)}</div>{note(t,D(b))}{row(btn(t,"Accept","noop","go")+btn(t,"Reject","noop"))}</div>'
    src=f'<a href="https://example.com" style="font-size:14px;text-decoration:underline">Open source</a>'
    return (sh('sChat','Jarvis',said('The passport is the late one. Fill the form now?')+said('After the dentist',True)+said('Fine. It stays in focus for this afternoon.'))
     +sh('sCapture','Capture',field('Say or type anything','')+row(btn(t,'Save to inbox','close','go')))
     +sh('sItem',N('Renew passport'),note(t,D('Home admin · was due Thursday 10 December'),14)+row(btn(t,'Do now','focus','go')+btn(t,'New date','openDate','move')+btn(t,'Waiting for…','close')+btn(t,'Drop','openDrop','drop')))
     +sh('sDate','New date',row(btn(t,'Tomorrow, Tue 15','moved','move')+btn(t,'Friday 18','moved','move')+btn(t,'Next Monday 21','moved','move')+btn(t,'Pick a day…','moved')))
     +sh('sDrop','Drop this?',note(t,D('It leaves your lists. You can undo right after.'),14)+row(btn(t,'Yes, drop','drop','drop')+btn(t,'Keep it','close')))
     +sh('sOver','3 overdue',note(t,N('Renew passport'),16)+note(t,N('Send the tax form'),16)+note(t,N('Book the car service'),16)+row(btn(t,'Decide one by one','openItem','go')))
     +sh('sNot','Not this one?',row(btn(t,'Make it smaller','acted','go')+btn(t,'Swap','acted')+btn(t,'Blocked','acted')+btn(t,'Move','openMove','move')))
     +sh('sMove','Move to',row(btn(t,'Tomorrow, Tue 15','acted','move')+btn(t,'Friday 18','acted','move')+btn(t,'Pick a day and time…','acted')))
     +sh('sCancel','Cancel this appointment?',note(t,D('It leaves your calendar. You can undo right after.'),14)+row(btn(t,'Yes, cancel it','acted','drop')+btn(t,'Keep it','close')))
     +sh('sAppt',N('Dentist'),note(t,D('Today 11:00 to 11:45 · leave at 10:30'),14)+row(btn(t,'Move','openMove','move')+btn(t,'Cancel appointment','openCancel','drop')))
     +sh('sAdd','New appointment',field('What','Haircut')+field('Day','Wed 16 Dec')+field('From','17:00')+field('Leave before','20 min')+note(t,'Repeats')+row(btn(t,'Never','noop')+btn(t,'Daily','noop')+btn(t,'Weekdays','noop')+btn(t,'Weekly','noop')+btn(t,'Monthly','noop'))+row(btn(t,'Save','acted','go')))
     +sh('sJump','Jump to',note(t,'Weeks')+row(btn(t,'21 Dec','close')+btn(t,'28 Dec','close')+btn(t,'4 Jan','close'))+note(t,'Months')+row(btn(t,'January','close')+btn(t,'February','close')+btn(t,'March','close'))+row(btn(t,'+ Add appointment','openAdd','go')))
     +sh('sReview','Weekly review',note(t,'Three conclusions. Accept or reject each.',14)+concl('Passport keeps slipping','Moved 3 times in 2 weeks')+concl('Balcony garden has no next step','No action since 28 Nov')+concl('Health is quiet','Nothing changed in 14 days'))
     +sh('sQueue','11 queued',note(t,D('Waiting to be handed to Gemini'),14)+field(N('Idea about the garden wall'),'voice')+field(N('Ask about the invoice'),'typed')+row(btn(t,'Hand over to Gemini','close','go')))
     +sh('sChanged','What changed',field(N('Passport renewal'),'filed')+field(N('Balcony garden'),'new step')+field(N('Kitchen repaint'),'date moved'))
     +sh('sArea',N('Home admin'),note(t,D('Red because one hard deadline was missed.'),14)+field(N('Passport renewal'),'project')+field(N('Fill the passport form'),'next'))
     +sh('sSync','Sign in again',note(t,'Jarvis Memory refused the sign-in. What you change is kept and sent after you sign in.',14)+row(btn(t,'Sign in','close','go')+btn(t,'Later','close')))
     +sh('sSources','Sources',field('Stage picture','title, author, year')+src+note(t,'Jarvis coach line, not a quote.',14)))

LOGIC='''class Component extends DCLogic {
constructor(p){super(p);this.state=Object.assign({sheet:'',done:{},talk:0,compact:false,hidden:false,peek:false,focus:false,dropped:false,chip:'next',toast:'',ask:false},INIT);}
renderVals(){
const s=this.state, set=(o)=>this.setState(o);
const n=Object.values(s.done).filter(Boolean).length;
const item=(k)=>({tick:()=>set({done:Object.assign({},s.done,{[k]:!s.done[k]}),toast:s.done[k]?'':'Done',last:{done:s.done}}),dot:s.done[k]?'background:'+AC+';box-shadow:0 0 18px 6px '+AC:'',mark:s.done[k]?'✓':'',name:s.done[k]?'text-decoration:line-through;opacity:.6':''});
const open=(x)=>()=>set({sheet:x});
const talk=s.talk;
const v={noop:()=>{},close:()=>set({sheet:''}),openChat:open('chat'),openCapture:open('capture'),openItem:open('item'),openNot:open('not'),openSync:open('sync'),openArea:open('area'),openDate:open('date'),openDrop:open('drop'),openMove:open('move'),openCancel:open('cancel'),openOver:open('over'),openAppt:open('appt'),openAdd:open('add'),openJump:open('jump'),openReview:open('review'),openQueue:open('queue'),openChanged:open('changed'),openSources:open('sources'),
focus:()=>set({focus:true,sheet:'',toast:'In focus',last:{focus:s.focus}}),start:()=>set({focus:true,toast:'Started',last:{focus:s.focus}}),
drop:()=>set({dropped:true,sheet:'',toast:'Dropped',last:{dropped:s.dropped}}),moved:()=>set({sheet:'',dropped:true,toast:'Moved',last:{dropped:s.dropped}}),
acted:()=>set({sheet:'',toast:'Saved',last:{}}),uncheck:()=>set({done:{},toast:'Unchecked',last:{done:s.done}}),
undo:()=>set(Object.assign({toast:''},s.last||{})),
yes:()=>set({ask:false,talk:2}),no:()=>set({ask:false}),
stealth:()=>set({hidden:!s.hidden}),peek:()=>set({peek:!s.peek}),mic:()=>set({talk:(talk+1)%3,ask:false}),
onScroll:(e)=>{const y=e.target.scrollTop;if(!s.compact&&y>36)set({compact:true});else if(s.compact&&y<4)set({compact:false});},
expand:()=>set({compact:false}),
live:talk>0,compact:s.compact,full:!s.compact,focused:s.focus,unfocused:!s.focus,kept:!s.dropped,
toast:!!s.toast,toastText:s.toast,asking:s.ask,offering:!s.ask&&talk===0,hasQueue:!s.noQueue,queued:s.noQueue?'':'11 queued',
line1:s.ask?'May I speak?':talk===1?'Listening…':talk===2?'Ten minutes. Now or after?':s.hidden?'Task':s.line1||'Fill the passport form',
line2:s.ask?'Something on today changed':talk===1?'Tap the mic when you finish':talk===2?'Jarvis is speaking':s.hidden?'Next for you':s.line2||(n?n+' done today':'10 minutes, before you leave'),
ui:s.peek?'opacity:0;pointer-events:none':'opacity:1',
scrim:s.peek?'opacity:0':talk>0?'opacity:1':n?'opacity:.5':'opacity:.85',
personaStyle:s.hidden?'display:none':'display:flex',stageOn:!s.hidden,peeking:s.peek};
['a','b','c','d','e','f','g','h','i'].forEach((k)=>v[k]=item(k));
['move','cancel','chat','capture','item','not','sync','area','date','drop','over','appt','add','jump','review','queue','changed','sources'].forEach((k)=>v['s'+k[0].toUpperCase()+k.slice(1)]=s.sheet===k);
['next','inbox','projects','waiting','someday','check'].forEach((k)=>{v['is_'+k]=s.chip===k;v['go_'+k]=()=>set({chip:k});v['on_'+k]=s.chip===k?'background:'+AC+';color:'+ON:'';});
v.n={};Object.keys(NM).forEach((k)=>{const [text,detail]=NM[k];v.n[k]=s.hidden?(detail?'':'Task'):text;});
return v;}
}'''

def page(t,name,ttl,w,h,body,init=None,stage=None):
    persona_bits=''
    if t.mj:
        persona_bits=(f'<sc-if value="{{{{ peeking }}}}"><div style="position:absolute;left:0;right:0;bottom:28px;display:flex;flex-direction:column;align-items:center;gap:10px"><div style="font-size:13px;color:{t.soft}">Jarvis coach line, not a quote</div><div style="display:flex;gap:10px">{btn(t,"Back","peek")}{btn(t,"Sources","openSources")}{rbtn(t,"Talk to Jarvis",MIC,"mic",t.ac,t.on,50)}</div></div></sc-if>')
    sh=sheets(t)
    nm={v:[k.lstrip('\x00'),k.startswith('\x00')] for k,v in NAMES.items()}
    logic=f"const AC='{t.ac}',ON='{t.on}',INIT={json.dumps(init or {})},NM={json.dumps(nm,ensure_ascii=False).replace(chr(39),chr(92)+chr(39))};\n"+LOGIC
    (P/name).write_text(f'''<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<title>{ttl}</title>
<script src="./support.js"></script>
</head>
<body>
<x-dc>
<helmet>
<link href="https://fonts.googleapis.com/css2?family=Sora:wght@300;400;600&display=swap" rel="stylesheet">
<style>
{css(t)}
</style>
</helmet>
<div style="position:relative;width:{w}px;height:{h}px;overflow:hidden;font-family:'Sora',sans-serif;background:{t.bg};color:{t.fg}">
<div aria-hidden="true" style="position:absolute;inset:0;overflow:hidden">{world(t,w,h)}</div>
{persona(t)}
{scrim(t,w)}
<div style="position:absolute;inset:0;transition:opacity .4s;{{{{ ui }}}}">
{body}
</div>
{persona_bits}
{sh}
</div>
</x-dc>
<script type="text/x-dc" data-dc-script data-props='{{"$preview":{{"width":{w},"height":{h}}}}}'>
{logic}
</script>
</body>
</html>
''')

def phone(t,name,cur,ttl,sub,content,fixed='',init=None,banner='',stage=None):
    scroll='onScroll="{{ onScroll }}" ' if cur=='Calendar' else ''
    b=(f'<div style="height:100%;box-sizing:border-box;padding:20px 16px 12px;display:flex;flex-direction:column;gap:10px">{topbar(t,ttl,sub)}{banner}{fixed}'
       f'<div {scroll}style="flex:1;min-height:0;overflow-y:auto;scrollbar-width:none;display:flex;flex-direction:column;gap:12px">{content}</div>{strip(t)}{tabs(t,cur)}</div>')
    page(t,name,name.split('.')[0],390,844,b,init,stage)

boards={}; order=[]
def add(f,x,y,w,h,ttl):
    boards[f]={"x":x,"y":y,"w":w,"h":h,"title":ttl,"page":"dc","is_interactive":True}; order.append(f)
def banner(t,text,action,click): return f'<div style="display:flex;align-items:center;gap:10px;padding:4px 4px 4px 14px;border-radius:99px;background:#4A1F1A;color:#FFE0D9;font-size:13px"><span style="flex:1">{text}</span>{btn(t,action,click)}</div>'
pad='<div style="height:140px;flex:none"></div>'
for i,mj in enumerate([False,True]):
    t=T(mj); y=i*1000; tag='MJ stage' if mj else 'Default'; st=(286,196) if mj else None
    addbtn=f'<div style="display:flex;justify-content:flex-start">{btn(t,"+ Appointment","openAdd")}</div>'
    phone(t,f'Calendar{t.suf}.dc.html','Calendar','Today','Mon 14 Dec',path(t)+addbtn+pad,week(t)+hero(t),stage=st)
    phone(t,f'Lists{t.suf}.dc.html','Lists','Lists','Ready to do',lists_body(t),chips(t))
    phone(t,f'Areas{t.suf}.dc.html','Areas','Areas','How life is doing',areas_body(t))
    left=(f'<div style="width:390px;flex:none;display:flex;flex-direction:column;gap:12px;min-height:0">{week(t)}<div style="display:flex;align-items:center;gap:8px"><div style="flex:1;font-size:14px"><span style="color:{t.ac};font-weight:600">Next 11:00</span> {N("Dentist, leave at 10:30")}</div>{stagetap(t,44)}{btn(t,"+ Appointment","openAdd","soft","padding:0 12px;font-size:13px")}</div><div style="flex:1;min-height:0;overflow-y:auto;scrollbar-width:none">{path(t)}</div></div>')
    right=(f'<div style="flex:1;min-width:0;display:flex;flex-direction:column;gap:12px;min-height:0">{chips(t)}<div style="flex:1;min-height:0;overflow-y:auto;scrollbar-width:none;display:flex;flex-direction:column;gap:12px">{lists_body(t)}</div></div>')
    areas_pill=f'<div style="display:flex;justify-content:center;gap:6px"><span style="display:flex;align-items:center;min-height:44px;padding:0 22px;border-radius:99px;background:{t.fg};color:#0B0F1E;font-size:14px;font-weight:600">Calendar + Lists</span><a href="Areas{t.suf}.dc.html" style="display:flex;align-items:center;min-height:44px;padding:0 22px;font-size:14px;font-weight:600">Areas</a></div>'
    b=(f'<div style="height:100%;box-sizing:border-box;padding:20px 24px 14px;display:flex;flex-direction:column;gap:12px">{topbar(t,"Today","Mon 14 Dec")}<div style="flex:1;min-height:0;display:flex;gap:24px">{left}{right}</div>'
       f'<div style="display:flex;gap:24px;align-items:flex-end"><div style="width:390px;flex:none">{areas_pill}</div><div style="flex:1;min-width:0;display:flex;flex-direction:column;gap:8px">{strip(t)}</div></div></div>')
    page(t,f'Unfolded{t.suf}.dc.html','Unfolded',840,820,b,stage=None)
    add(f'Calendar{t.suf}.dc.html',0,y,390,844,f'{tag} · Calendar'); add(f'Lists{t.suf}.dc.html',470,y,390,844,f'{tag} · Lists'); add(f'Areas{t.suf}.dc.html',940,y,390,844,f'{tag} · Areas'); add(f'Unfolded{t.suf}.dc.html',1410,y,840,820,f'{tag} · Unfolded')
t=T(False)
changed=f'<div style="display:flex;align-items:center;gap:10px;padding:6px 6px 6px 16px;border-radius:99px;background:{t.card};font-size:14px"><span style="flex:1">Gemini changed 3 things</span>{btn(t,"Show","openChanged")}</div>'
phone(t,'StateAsk.dc.html','Calendar','Today','Mon 14 Dec',changed+path(t,False)+pad,week(t)+hero(t),init={"ask":True})
phone(t,'StateEmpty.dc.html','Calendar','Today','Tue 15 Dec',card(t,'Nothing fixed today',note(t,'The day is yours. Pick from Next, or add an appointment.',15)+row(btn(t,'+ Appointment','openAdd')+f'<a href="Lists.dc.html" style="display:flex;align-items:center;min-height:44px;padding:0 17px;border-radius:99px;background:rgba(255,255,255,.13);font-size:14px;font-weight:600">Next actions</a>')),week(t),init={"noQueue":True,"line2":"A quiet day"})
phone(t,'StateOffline.dc.html','Calendar','Today','Mon 14 Dec',path(t,False)+pad,week(t)+hero(t),init={"line2":"Offline, kept on phone"},banner=f'<div style="font-size:13px;color:{t.soft};padding:8px 14px;border-radius:99px;background:{t.card}">Offline. Changes stay on this phone and send later.</div>')
phone(t,'StateSignedOut.dc.html','Calendar','Today','Mon 14 Dec',path(t,False)+pad,week(t)+hero(t),banner=banner(t,'Sign-in refused. Sync is paused.','Fix','openSync'))
for i,(f,n) in enumerate([('StateAsk','Asks before speaking · what changed'),('StateEmpty','Empty day'),('StateOffline','Offline'),('StateSignedOut','Signed out')]):
    add(f+'.dc.html',i*470,2000,390,844,n)
old=json.loads((P/'canvas.json').read_text())
for k,v in old['boards'].items():
    if not v.get('page'): boards[k]=v
old['boards']=boards
old['order']=[o for o in old['order'] if not old['boards'].get(o,{}).get('page') and o in boards]+order
old['notes']['u']['text']='D + C: tap, tick, talk, scroll (rows: Default, MJ, states)'
(P/'canvas.json').write_text(json.dumps(old,indent=1))
