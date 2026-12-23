// Run with Node and an existing Playwright installation.
const assert = require('node:assert/strict');
const {pathToFileURL} = require('node:url');
const fs = require('node:fs');
const {chromium} = require('playwright');

(async () => {
  process.chdir(__dirname);
  const url = pathToFileURL(__dirname+'/index.html').href;
  const browser = await chromium.launch({channel:'chrome'});
  const errors = [];
  const open = async ({guide,...options})=>{
    const p = await browser.newPage({offline:true,...options});
    p.setDefaultTimeout(4000);
    if (!guide) await p.addInitScript(()=>localStorage.setItem('forma.guided','1'));
    p.on('pageerror', e=>errors.push(e.message));
    p.on('request', r=>{if(/^https?:/.test(r.url())) errors.push(r.url())});
    await p.goto(url);
    await p.locator('#palette button').first().waitFor({state:'attached'});
    return p;
  };
  const middle = async locator=>{const b=await locator.boundingBox();return [b.x+b.width/2,b.y+b.height/2,b]};
  const drag = async (p,from,to,steps=6)=>{await p.mouse.move(...from);await p.mouse.down();await p.mouse.move(...to,{steps});await p.mouse.up()};
  const file = (name,mimeType,data)=>({name,mimeType,buffer:Buffer.from(data)});
  try {
    // Editor, palette, files, and persistence on both target viewports.
    for (const [width,height] of [[1440,900],[390,844]]) {
      const mobile = width===390;
      const p = await open({viewport:{width,height},hasTouch:mobile,isMobile:mobile,reducedMotion:'reduce'});
      const el = s=>p.locator(s), click = s=>mobile ? el(s).first().tap() : el(s).first().click();
      const fit = async ()=>assert.ok(await p.evaluate(()=>document.documentElement.scrollWidth<=innerWidth),'No sideways scroll');
      const palette = ()=>el('#palette').innerHTML();
      const tiles = ()=>el('.page').nth(0).locator('.cell').count();
      const customize = async ()=>{if(mobile){await click('#dialR');await click('#customize');await p.waitForTimeout(100)}};
      if(!mobile){
        await p.getByRole('link',{name:'Ir a personalización'}).focus();
        await p.keyboard.press('Enter');
        assert.equal(await p.evaluate(()=>document.activeElement.id),'settings');
        await p.keyboard.press('Tab');
        assert.equal(await p.evaluate(()=>document.activeElement.dataset.tab),'appearance');
        assert.equal(await el('[data-tab=feel]').getAttribute('aria-controls'),'feel');
        await p.evaluate(()=>{document.activeElement.blur();scrollTo(0,0)});
      }
      await fit();
      await p.screenshot({path:`evidence/${mobile?'mobile':'desktop'}.png`,fullPage:true});
      await p.keyboard.press('Tab');
      assert.ok(await p.evaluate(()=>document.activeElement.matches(':focus-visible')));
      await p.evaluate(()=>scrollTo(0,0));

      if (mobile) {
        // Holding a tile with a real touch opens the panel on that tile.
        const [x,y] = await middle(el('.page').first().locator('.cell').nth(3));
        const cdp = await p.context().newCDPSession(p);
        const touch = (type,points)=>cdp.send('Input.dispatchTouchEvent',{type,touchPoints:points});
        await touch('touchStart',[{x:320,y:300}]);
        for (const at of [250,180,110]) await touch('touchMove',[{x:at,y:302}]);
        await touch('touchEnd',[]);
        assert.equal(await el('#spaces button').nth(1).getAttribute('aria-pressed'),'true','Swipe changes screen');
        await click('#spaces button');
        assert.equal(await el('#spaces button').first().getAttribute('aria-pressed'),'true','The first tap after a swipe counts');
        // Swiping across a gap changes screen; it never resizes.
        const gap = await (async()=>{const b=await el('.page').first().locator('.cell').first().boundingBox();return [b.x+b.width/2,b.y+b.height]})(), ratios = ()=>p.evaluate(()=>JSON.stringify(state.screens));
        const same = await ratios();
        await touch('touchStart',[{x:gap[0]+60,y:gap[1]}]);
        for (const at of [30,-10,-60]) await touch('touchMove',[{x:gap[0]+at,y:gap[1]+2}]);
        await touch('touchEnd',[]);
        assert.equal(await ratios(),same);
        assert.equal(await el('#spaces button').nth(1).getAttribute('aria-pressed'),'true');
        await click('#spaces button');
        // Pulling up opens every app.
        await touch('touchStart',[{x:200,y:600}]);
        for (const at of [540,470,400]) await touch('touchMove',[{x:202,y:at}]);
        await touch('touchEnd',[]);
        assert.ok(await el('#drawer').isVisible());
        await click('#close');
        // Holding a widget edits in place, at full size.
        const wide = (await el('#frame').boundingBox()).width;
        await touch('touchStart',[{x:x,y:y+150}]);await p.waitForTimeout(600);await touch('touchEnd',[]);
        await el('#tools').waitFor();
        assert.equal((await el('#frame').boundingBox()).width,wide);
        await p.waitForTimeout(100);
        const lowest = await el('.page').first().locator('.tile').evaluateAll(a=>Math.max(...a.map(t=>t.getBoundingClientRect().bottom)));
        assert.ok(lowest<=(await el('#editbar').boundingBox()).y,'The edit bar never covers a tile');
        assert.equal(await p.locator('.page .grip').count(),0,'Only one kind of handle');
        const id = await p.evaluate(()=>{const t=screen().find(t=>t.kind==='clock');pick(t.id);return t.id}), own = el(`.cell[data-id="${id}"]`), was = await own.boundingBox(), g = await middle(el('#handles [data-side=bottom]'));
        await touch('touchStart',[{x:g[0],y:g[1]}]);await touch('touchMove',[{x:g[0],y:g[1]+30}]);await touch('touchMove',[{x:g[0],y:g[1]+50}]);await touch('touchEnd',[]);
        await p.waitForTimeout(150);
        assert.ok(Math.abs((await own.boundingBox()).height-was.height*4/3)<2,'It stretches by whole cells');
        await p.screenshot({path:'evidence/mobile-edit.png'});
        await click('[data-bar=undo]');
        await click('[data-bar=done]');
        assert.equal(await el('#editbar').isVisible(),false);
        await customize();
        await p.screenshot({path:'evidence/mobile-style.png'});
      }
      const surface = el('details:has([data-finish]) summary');
      assert.equal(await surface.count(),1);
      await surface.press('Enter');
      assert.equal(await el('[data-finish=frost]').isVisible(),false);
      await surface.press('Space');
      assert.ok(await el('[data-finish=frost]').isVisible());
      assert.equal(await el('#appearance').evaluate(e=>e.scrollWidth<=e.clientWidth),true);
      const initial = await palette();
      await click('#papers button:nth-child(2)');
      assert.notEqual(await palette(),initial);
      await click('[data-clock=serif]');

      if (!mobile) {
        assert.equal(await el('#time').isVisible(),false,'Status bar time is off by default');
        await click('#barClock');
        assert.equal(await el('#time').isVisible(),true);
        await click('#undo');
      }
      await click('[data-do=edit]');
      const count = await tiles(), first = el('.page').nth(0), hit = async cell=>{const [x,y]=await middle(cell);mobile?await p.touchscreen.tap(x,y):await p.mouse.click(x,y)};
      await hit(first.locator('.cell:has(.music)'));
      const gone = el('[data-tool=clear]');
      assert.equal(await el('.shut').count(),0,'Nothing covers the tile');
      const others = await p.evaluate(()=>JSON.stringify(screen().filter(t=>t.kind!=='music')));
      await gone.click();
      assert.equal(await tiles(),count-1);
      assert.equal(await p.evaluate(()=>JSON.stringify(screen())),others,'Nothing moves to fill the gap');
      await click('[data-bar=add]');
      assert.deepEqual(await el('#mini button').evaluateAll(a=>a.map(b=>b.innerText.split('\n')[0].trim())),['Grupo de apps','Reloj','Clima','Música','Fecha','Batería','Accesos']);
      await click('#mini [data-kind=apps]');
      await click('#picker [data-app=Telegram]');
      await click('#picker [data-app=WhatsApp]');
      await click('[data-end=yes]');
      assert.deepEqual(await first.locator('.picked .app').evaluateAll(a=>a.map(b=>b.dataset.app)),['Telegram','WhatsApp']);
      await click('[data-tool=look]');await click('#mini [data-tone=accent]');await click('#mini [data-done]');
      assert.match(await first.locator('.picked .tile').getAttribute('class'),/accent/);
      assert.equal(await p.evaluate(()=>JSON.stringify(screen().slice(0,-1))),others);
      await click('[data-bar=pages]');
      await click('[data-page-add]');
      assert.equal(await el('.page').count(),4);
      assert.equal(await el('.page').nth(3).locator('.cell').count(),0,'A new screen starts empty');
      await click('[data-page-drop]');
      assert.equal(await el('.page').count(),3);
      await click('[data-page="0"]');
      await p.evaluate(()=>{$('#mini').hidden=true;drawEditing()});
      await click('[data-bar=done]');
      if (mobile) await customize();
      await fit();
      await click('[data-tab=feel]');
      await fit();

      if (mobile) await click('#done');
      await click('#dialR');
      await el('#query').fill('zzzzzzzz');
      assert.match(await el('#results').innerText(),/No hay apps/);
      await click('.clear-search');
      await el('#query').fill('camara');
      assert.equal(await el('#results button').first().getAttribute('aria-label'),'Cámara');
      await el('#query').fill('spot');
      await click('#results button');
      assert.equal(await el('.window').getAttribute('aria-label'),'Spotify');
      await click('.window [data-win=close]');
      assert.equal(await el('.window').count(),0);

      await customize();
      await click('[data-tab=appearance]');
      const previous = await palette();
      await el('#file').setInputFiles(file('broken.png','image/png','invalid'));
      await el('#toast').filter({hasText:/No se pudo leer/}).waitFor();
      assert.equal(await palette(),previous);
      const green = await p.evaluate(()=>{const c=document.createElement('canvas'),x=c.getContext('2d');x.fillStyle='#00ee77';x.fillRect(0,0,300,150);return c.toDataURL().split(',')[1]});
      await el('#file').setInputFiles({name:'green.png',mimeType:'image/png',buffer:Buffer.from(green,'base64')});
      await p.waitForFunction(old=>document.querySelector('#palette').innerHTML!==old,previous);
      const saved = await palette();
      const download = p.waitForEvent('download');
      if(mobile) await click('[data-tab=feel]');
      await click(mobile?'.finish [data-do=save]':'#save');
      if(mobile) await click('[data-tab=appearance]');
      const json = fs.readFileSync(await (await download).path());
      const design = JSON.parse(json);
      assert.match(design.image,/^data:image/);
      assert.equal(design.screens.length,3);
      assert.match(design.theme.accent,/^#[0-9a-f]{6}$/);
      await click('#papers button:first-child');
      await el('#restore').setInputFiles(file('design.json','application/json',json));
      await p.waitForFunction(old=>document.querySelector('#palette').innerHTML===old,saved);
      await p.reload();
      await p.waitForFunction(old=>document.querySelector('#palette').innerHTML===old,saved);
      const deep = n=>n?{dir:'row',ratio:.5,a:{kind:'clock'},b:deep(n-1)}:{kind:'clock'};
      for (const bad of ['{"screens":[{"kind":"clock"}],"wallpaper":"custom","image":"javascript:1"}','{"screens":[{"kind":"<img>"}]}',JSON.stringify({screens:[deep(40)]}),'{"screens":[[{"kind":"nope"}]]}','[]','nope']) {
        await el('#restore').setInputFiles(file('bad.json','application/json',bad));
        await el('#toast').filter({hasText:/no es un diseño/}).waitFor();
        assert.equal(await palette(),saved);
        await p.evaluate(()=>document.querySelector('#toast').textContent='');
      }
      console.log(width,height,'OK');
      await p.close();
    }

    // Launcher with motion on.
    const p = await open({viewport:{width:1440,height:900}});
    const settle = ()=>p.waitForTimeout(650);
    const page = n=>p.locator('.page').nth(n);
    const frame = name=>p.locator('#frame').screenshot({path:`evidence/${name}.png`});
    const [cx,cy,phone] = await middle(p.locator('#phone'));
    await settle();

    // Swipe between screens; a swipe must not open the app under the finger.
    for (const n of [1,2]) {
      await drag(p,[cx+90,cy],[cx-90,cy]);await settle();
      assert.equal(await p.locator('#spaces button').nth(n).getAttribute('aria-pressed'),'true');
      assert.equal(await p.locator('.window').count(),0);
      await frame('screen-'+(n+1));
    }
    await p.locator('#spaces button').first().click();await settle();
    await frame('screen-1');
    const glyph = ()=>p.locator('#dialR svg').evaluate(e=>+getComputedStyle(e).opacity);
    assert.equal(await glyph(),.5,'Corner keys are discreet by default');

    // The page mark stretches with the finger, resists, lets go, and then rests.
    const mark = ()=>p.evaluate(()=>({gap:Math.abs(drop.head-drop.tail),free:drop.free,running:drop.running,head:drop.head,neck:document.querySelector('#drop path').getAttribute('d').includes('Q')}));
    await p.mouse.move(cx+120,cy);await p.mouse.down();await p.mouse.move(cx-20,cy,{steps:6});await p.waitForTimeout(120);
    const pulled = await mark();
    assert.ok(pulled.gap>.3&&pulled.neck&&!pulled.free,'Half way it is stretched but still attached');
    await p.locator('.dock').screenshot({path:'evidence/drop-stretched.png'});
    await p.mouse.move(cx-150,cy,{steps:6});await p.waitForTimeout(500);
    assert.ok((await mark()).gap<.1,'Past its limit it lets go and catches up');
    await p.mouse.up();await p.waitForTimeout(900);
    assert.deepEqual([(await mark()).head,(await mark()).running],[1,false],'It settles and stops working');
    await p.locator('#spaces button').first().click();await p.waitForTimeout(900);
    assert.equal((await mark()).head,0);

    // Widgets respond in place.
    await page(0).locator('[data-act=play]').click();
    assert.equal(await page(0).locator('[data-act=play]').getAttribute('aria-label'),'Reproducir');
    const beat = ()=>page(0).locator('.beat').evaluate(c=>c.toDataURL());
    const moving = async ()=>{const a=await beat();await p.waitForTimeout(300);return a!==await beat()};
    await p.waitForTimeout(2500);
    assert.equal(await moving(),false,'The drawing rests when paused');
    assert.equal(await p.evaluate(()=>ticking),false,'Nothing runs while paused');
    // A frame stamped before the call that asked for it must not break a drawing that has just appeared.
    assert.equal(await p.evaluate(()=>{const c=document.querySelector('#strip .beat');c.look=c.from=c.mix=undefined;last=performance.now()+100;danceStep(performance.now());return c.mix}),1);
    await page(0).locator('[data-act=play]').click();
    assert.ok(await moving(),'It moves again on play');
    const drawn = new Set;
    for (const look of ['wave','pulse','vinyl','tape','rain','cover','bars']) {
      await p.evaluate(()=>startEditing(leaves(screen()).find(t=>t.kind==='music').id));
      await p.locator('[data-tool=look]').click();
      if (look==='wave') {await p.waitForTimeout(300);await frame('music-looks')}
      await p.locator(`#mini button[data-look=${look}]`).click();
      await p.locator('#mini [data-done]').click();
      await p.locator('[data-bar=done]').click();await settle();
      assert.equal(await page(0).locator('.beat').getAttribute('data-look'),look);
      assert.ok(await moving(),look+' moves');
      drawn.add(await beat());
      await page(0).locator('.cell:has(.music)').screenshot({path:`evidence/music-${look}.png`});
    }
    assert.equal(drawn.size,7);
    // Trying looks never closes the dialog or rebuilds the tile: one drawing melts into the next.
    await p.evaluate(()=>{startEditing(screen().find(t=>t.kind==='music').id);styleTile(picked);window.keep=[document.querySelector('#strip .beat'),document.querySelector('#mini .looks')];window.shut=0;window.blend=false;(function look(){blend||=keep[0].mix<1&&keep[0].from==='bars';requestAnimationFrame(look)})();new MutationObserver(()=>{if($('#mini').hidden)shut++}).observe($('#mini'),{attributes:true})});
    await p.locator('#mini button[data-look=tape]').click();await p.waitForTimeout(600);
    assert.ok(await p.evaluate(()=>blend),'It blends');
    await p.locator('#mini button[data-look=cover]').click();await p.waitForTimeout(600);
    assert.deepEqual(await p.evaluate(()=>[shut,...keep.map(e=>e.isConnected),keep[0].dataset.look,document.querySelector('#mini [data-look=cover]').getAttribute('aria-pressed')]),[0,true,true,'cover','true']);
    await p.locator('#mini button[data-look=bars]').click();await p.locator('#mini [data-done]').click();await p.locator('[data-bar=done]').click();
    // The song drives the drawing: its own rhythm without sound, and the real levels with it.
    assert.deepEqual(await p.evaluate(()=>{const of=k=>{newSong(k);return [song.bpm,song.a].join()},a=of('A|1');return [a!==of('B|2'),a===of('A|1')]}),[true,true],'Each song has its own movement, always the same');
    const columns = await p.evaluate(()=>{sound(Array.from({length:16},(_,i)=>i<8?1:0));const b=q=>band(q,1);return [b(0),b(1)]});
    assert.ok(columns[0]>.9&&columns[1]<.05,'With sound, bass and treble are the real ones');
    await p.waitForTimeout(800);
    assert.ok(await p.evaluate(()=>!hearing()),'Without news it returns to its own rhythm');
    await p.evaluate(()=>newSong('Ruta nocturna|Radio Forma'));
    assert.equal(await p.evaluate(()=>clean({screens:[[{kind:'music',look:'constructor'}]]}).screens[0][0].look),'bars');
    await p.evaluate(()=>showAll());await p.waitForTimeout(1200);
    assert.equal(await p.evaluate(()=>ticking),false,'It also rests behind the app list');
    await p.evaluate(()=>closeDrawer());assert.ok(await moving());

    // Circles: every widget keeps its content inside the disc, and the dialog never hides the tile it edits.
    const inDisc = kind=>p.evaluate(kind=>{
      const id=leaves(screen()).find(t=>t.kind===kind).id,disc=document.querySelector(`.cell[data-id="${id}"] .tile`),b=disc.getBoundingClientRect(),R=b.width/2;
      const far=[...disc.querySelectorAll('circle,.play,.name')].filter(e=>e.getClientRects().length).map(e=>{const q=e.getBoundingClientRect();return Math.hypot(q.x+q.width/2-b.x-R,q.y+q.height/2-b.y-R)});
      return [Math.abs(b.width-b.height)<1,Math.max(0,...far)/R];
    },kind);
    const apart = ()=>p.evaluate(()=>{const r=[...document.querySelectorAll('.picked .ico')].map(e=>e.getBoundingClientRect());return r.every((a,i)=>r.every((b,j)=>i===j||a.right<=b.left+.5||b.right<=a.left+.5||a.bottom<=b.top+.5||b.bottom<=a.top+.5))});
    for (const kind of ['clock','music','battery','apps']) {
      await p.evaluate(kind=>{startEditing(leaves(screen()).find(t=>t.kind===kind).id)},kind);
      await p.locator('[data-tool=look]').click();
      await p.locator('[data-shape=round]').click();await settle();
      const [a,b] = await Promise.all([page(0).locator('.picked').boundingBox(),p.locator('#mini').boundingBox()]);
      assert.ok(a.y+a.height/2<b.y||a.y+a.height/2>b.y+b.height,kind+' stays in view');
      if (kind==='clock') await frame('style-dialog');
      await p.locator('#mini [data-done]').click();
      if (kind==='apps') assert.ok(await apart(),'Icons in a circle do not overlap');
      const [even,reach] = await inDisc(kind);
      assert.ok(even&&reach<=1,`${kind} fits its circle: ${reach}`);
    }
    assert.deepEqual(await p.evaluate(()=>['clock','music','battery'].map(k=>leaves(screen()).find(t=>t.kind===k).look)),['hands','vinyl','ring']);
    await p.locator('[data-bar=done]').click();await settle();
    await frame('circles');
    await p.evaluate(()=>{const s=structuredClone(state.screens);leaves(s[0]).find(t=>t.kind==='clock').look='ring';leaves(s[1]).find(t=>t.kind==='calendar').look='ring';leaves(s[1]).find(t=>t.kind==='calendar').shape='round';leaves(s[1]).find(t=>t.kind==='clock').look='ring';set({screens:s})});
    await settle();await frame('circles-ring');
    await p.locator('#spaces button').nth(1).click();await settle();await frame('circles-2');
    await p.locator('#spaces button').first().click();
    const kept = await p.evaluate(()=>clean(JSON.parse(JSON.stringify(state))).screens.flat().map(t=>t.look+t.shape).join());
    assert.equal(kept,await p.evaluate(()=>state.screens.flat().map(t=>t.look+t.shape).join()),'Styles survive saving');
    await p.evaluate(()=>set({screens:DEFAULTS.screens}));await settle();

    // Widgets open the app behind them; music asks once and remembers.
    await page(0).locator('.cell:has(.clock)').click();await settle();
    assert.equal(await p.locator('.window').getAttribute('aria-label'),'Reloj');
    await p.locator('#gesture').click();await settle();
    await page(0).locator('.music .art').click();
    assert.match(await p.locator('#mini').innerText(),/Spotify/);
    await frame('music-choice');
    await p.locator('#mini [data-player=Spotify]').click();await settle();
    assert.equal(await p.locator('.window').getAttribute('aria-label'),'Spotify');
    await p.locator('#gesture').click();await settle();
    await page(0).locator('.music .art').click();await settle();
    assert.equal(await p.locator('.window').getAttribute('aria-label'),'Spotify','The choice is remembered');
    await p.locator('#gesture').click();await settle();

    // Apps open beside live tiles, a second app shares the screen, the divider resizes and dismisses.
    const full = (await p.locator('#strip').boundingBox()).height;
    await page(0).locator('[data-app=Spotify]').click();await settle();
    assert.ok((await p.locator('#strip').boundingBox()).height<full*.55);
    await frame('split-widgets');
    let [dx,dy] = await middle(p.locator('#divider'));
    await drag(p,[dx,dy],[dx,dy-70]);await settle();
    assert.ok(Math.abs((await middle(p.locator('#divider')))[1]-dy+70)<3);
    await page(0).locator('[data-app=Phone]').click();await settle();
    assert.equal(await p.locator('.window').count(),2);
    await frame('split-apps');
    [dx,dy] = await middle(p.locator('#divider'));
    await drag(p,[dx,dy],[dx,phone.y+phone.height*.86]);await settle();
    assert.equal(await p.locator('.window').count(),1);
    await p.locator('.window [data-win=size]').click();await settle();
    assert.ok(Math.abs((await p.locator('.window').boundingBox()).height-phone.height)<2,'Full screen');
    await p.locator('#gesture').click();await settle();
    assert.equal(await p.locator('.window').count(),0);
    assert.ok(Math.abs((await p.locator('#strip').boundingBox()).height-full)<1);

    // Thumb dial: opens where the thumb lands, keeps apps clear of the letters, and one motion can open an app.
    for (const [key,dir] of [['#dialR',-1],['#dialL',1]]) {
      const b = await p.locator(key).boundingBox(), y = b.y+b.height/2, x = dir<0?b.x+b.width-40:b.x+40;
      assert.ok(b.width>phone.width*.3,'Wide touch area');
      await p.mouse.move(x,y);await p.mouse.down();
      await p.mouse.move(x+dir*90,y-10,{steps:5});
      const low = await p.locator('#letter svg').getAttribute('aria-label');
      await p.mouse.move(x+dir*70,y-75,{steps:5});await p.waitForTimeout(400);
      const high = await p.locator('#letter svg').getAttribute('aria-label');
      assert.ok(high>low,'Sliding up moves through the alphabet');
      const knob = await p.locator('#arc b').boundingBox();
      assert.ok(Math.abs(knob.x+knob.width/2-x)<3,'The fan opens under the thumb');
      const letters = await p.locator('#arc span').evaluateAll(a=>Math.min(...a.map(s=>s.getBoundingClientRect().top)));
      const app = await p.locator('#results .app').first().boundingBox();
      assert.ok(app.y+app.height<=letters,'Apps never overlap the letters');
      assert.ok(dir>0?app.x+app.width/2<cx:app.x+app.width/2>cx,'Results start on the thumb side');
      await frame('dial-'+(dir>0?'left':'right'));
      if (dir<0) {
        await p.mouse.move(app.x+app.width/2,app.y+app.height/2,{steps:6});
        assert.equal(await p.locator('#letter svg').getAttribute('aria-label'),high,'The letter stays while choosing the app');
        await p.mouse.up();
        assert.equal(await p.locator('.window').count(),1);
        await p.locator('#gesture').click();await settle();
      } else {
        await p.mouse.up();
        assert.ok(await p.locator('#drawer').isVisible());
        await p.locator('#close').click();
      }
    }

    // Home bar switches hands and mirrors every screen.
    const left = async ()=>(await middle(page(0).locator('[data-app=Phone]')))[0]>phone.x+phone.width*.4;
    assert.ok(await left());
    const [bx,by] = await middle(p.locator('#gesture'));
    await drag(p,[bx,by],[bx-50,by]);await settle();
    assert.equal(await p.locator('#phone').getAttribute('data-hand'),'left');
    assert.ok(!await left(),'Left hand mirrors the tiles');
    assert.equal(await p.locator('#dialR').isVisible(),false);
    await frame('left-hand');
    await drag(p,[bx,by],[bx+50,by]);await settle();

    // Hold an app: menu, move into a widget, move back, several at once, and out of the app list.
    const home = ()=>p.evaluate(()=>state.screens.map(s=>leaves(s).map(t=>t.kind+':'+t.apps.join('+'))));
    const hold = async (locator,to)=>{const [x,y]=await middle(locator);await p.mouse.move(x,y);await p.mouse.down();await p.waitForTimeout(550);if(to)await p.mouse.move(to[0],to[1],{steps:8})};
    const app = a=>page(0).locator(`[data-app="${a}"]`);
    await hold(app('Camera'));
    assert.ok(await p.locator('#menu').isVisible());
    await frame('app-menu');
    await p.mouse.up();
    assert.equal(await p.locator('.window').count(),0,'Holding does not open the app');
    await p.locator('[data-menu=remove]').click();await settle();
    assert.equal(await app('Camera').count(),0);
    await p.locator('#undo').click();await settle();
    const [,,music] = await middle(page(0).locator('.cell:has(.music)'));
    await hold(app('Camera'),[music.x+music.width/2,music.y+music.height-14]);await p.waitForTimeout(250);
    await frame('app-drag');
    await p.mouse.up();await settle();
    assert.equal((await home())[0].some(t=>t==='apps:Camera'),false,'With no free place, a widget is not broken up');
    await p.evaluate(()=>{TOOLS.clear(screen().find(t=>t.kind==='weather'))});await settle();
    const empty = await p.evaluate(()=>{const b=boxOf({x:0,y:3,w:2,h:2});return [b.x+b.w/2,b.y+b.h/2]});
    await hold(app('Camera'),empty);await p.mouse.up();await settle();
    assert.ok((await home())[0].includes('apps:Camera'),'An app can stand alone in an empty place');
    await frame('app-alone');
    await hold(app('Camera'),await middle(app('Phone')));await p.mouse.up();await settle();
    assert.ok((await home())[0].some(t=>/Camera/.test(t)&&/Phone/.test(t)));
    assert.equal(await p.evaluate(()=>fits(screen(),{x:0,y:3,w:3,h:4})),true,'The place it left stays empty');
    await hold(app('Phone'));await p.mouse.up();
    await p.locator('[data-menu=many]').click();
    await app('Messages').click();
    assert.equal(await p.locator('[data-chosen]').count(),2);
    const [fx,fy] = await p.evaluate(()=>{const b=boxOf({x:0,y:3,w:3,h:4});return [b.x+b.w/2,b.y+b.h/2]});
    await hold(app('Phone'),[fx,fy]);
    assert.equal(await p.locator('#ghost b').innerText(),'2');
    await p.mouse.up();await settle();
    assert.ok((await home())[0].includes('apps:Phone+Messages'),'Several apps move together');
    await hold(app('Phone'),[phone.x+phone.width-8,cy]);await p.waitForTimeout(750);
    assert.equal(await p.locator('#spaces button').nth(1).getAttribute('aria-pressed'),'true','Holding at the edge turns the page');
    {const [gx,gy]=await middle(page(1).locator("[data-app=Gmail]"));await p.mouse.move(gx,gy,{steps:5});}await p.mouse.up();await settle();
    assert.ok((await home())[1].some(t=>/Phone/.test(t)&&/Gmail/.test(t)),'Apps move across screens');
    await p.locator('#spaces button').first().click();await settle();
    await p.locator('#dialR').click();await settle();
    await hold(p.locator('#results [data-app=Telegram]'),await middle(app('Messages')));
    assert.equal(await p.locator('#drawer').isVisible(),false,'The list steps aside while dragging');
    await p.mouse.up();await settle();
    assert.equal(await app('Telegram').count(),1);

    // Hold a widget and keep dragging: it swaps in the same motion.
    const ids = ()=>page(0).locator('.cell').evaluateAll(all=>all.map(c=>[c.dataset.id,c.style.left,c.style.top].join()).sort().join('|'));
    const order = await ids();
    await hold(page(0).locator('.cell:has(.music)'),await middle(page(0).locator('.cell:has([data-app=Maps])')));
    await p.mouse.up();await settle();
    assert.notEqual(await ids(),order);
    await p.screenshot({path:'evidence/edit.png'});
    await p.locator('[data-bar=undo]').click();await settle();
    assert.equal(await ids(),order);
    await p.locator('[data-bar=done]').click();
    await p.locator('[data-tab=feel]').click();await settle();
    await p.screenshot({path:'evidence/feel.png'});
    await p.locator('[data-keys=hidden]').click();
    assert.equal(await glyph(),0);
    await p.locator('#dialR').click();
    assert.ok(await p.locator('#drawer').isVisible(),'A hidden corner still responds');
    await p.locator('#close').click();
    await p.locator('[data-keys=subtle]').click();
    await p.locator('[data-tab=appearance]').click();

    // Frost covers every tile, stays readable on dark and light wallpapers, and steps back when a tile gets its own color.
    await p.locator('[data-tab=appearance]').click();
    await p.locator('[data-finish=frost]').click();
    // The cached wallpaper is the last layer on still Frost tiles, under the reflections and the veil.
    const aligned = await p.locator('.tile.frost').first().evaluate(tile=>{
      const phone=document.querySelector('#phone'), sample=tile.cloneNode(false);
      sample.style.cssText='--hw:390px;--hh:844px;--hx:-12px;--hy:-42px';
      phone.classList.add('still');
      phone.append(sample);
      const css=getComputedStyle(sample);
      const result=[css.backgroundSize.split(',')[2].trim(),css.backgroundPosition.split(',')[2].trim(),css.backdropFilter];
      sample.remove();
      phone.classList.remove('still');
      return result;
    });
    assert.deepEqual(aligned,['390px 844px','-12px -42px','none']);
    const contrast = async (label)=>{
      const tile = page(0).locator('.tile.frost:has([data-app=Spotify])');
      const shot = await tile.screenshot({path:`evidence/frost-${label}.png`});
      return p.evaluate(async src=>{
        const i=new Image;i.src=src;await i.decode();
        const c=document.createElement('canvas');c.width=i.width;c.height=i.height;const x=c.getContext('2d');x.drawImage(i,0,0);
        const d=x.getImageData(4,Math.round(i.height*.3),6,Math.round(i.height*.4)).data;let sum=0;
        for(let k=0;k<d.length;k+=4)sum+=.2126*linear(d[k])+.7152*linear(d[k+1])+.0722*linear(d[k+2]);
        const back=sum/(d.length/4),text=getComputedStyle(document.querySelector('.tile.frost')).color.match(/\d+/g).map(Number),t=.2126*linear(text[0])+.7152*linear(text[1])+.0722*linear(text[2]);
        return (Math.max(back,t)+.05)/(Math.min(back,t)+.05);
      },'data:image/png;base64,'+shot.toString('base64'));
    };
    for (const [n,label] of [[1,'amber'],[2,'night'],[3,'green'],[4,'paper']]) {
      await p.locator(`#papers button:nth-child(${n})`).click();
      await p.waitForFunction(()=>!document.querySelector('.reveal'));await p.waitForTimeout(1300);
      const c = await contrast(label);
      assert.ok(c>=4.5,`Frost text on ${label}: ${c}`);
      await frame('frost-screen-'+label);
    }
    await p.evaluate(()=>{startEditing(leaves(screen()).find(t=>t.kind==='music').id)});
    await p.locator('[data-tool=look]').click();await p.locator('#mini [data-tone=soft]').click();await p.locator('#mini [data-done]').click();
    assert.equal(await p.evaluate(()=>state.finish),'own');
    await p.locator('[data-bar=done]').click();
    await p.locator('#papers button:first-child').click();await settle();

    // Frost icons are the default and stay readable on every kind of tile.
    assert.equal(await p.evaluate(()=>state.icons),'frost');
    assert.equal(await p.evaluate(()=>clean({screens:[{kind:'clock'}],tint:false}).icons),'full','Older designs without tint keep the original icons');

    // The grid: what is empty stays empty, neighbors give way when stretched over, and tiles go where they are dropped.
    const at = kind=>p.evaluate(kind=>{const t=screen().find(t=>t.kind===kind);return [t.x,t.y,t.w,t.h]},kind);
    const cellsAway = async (x,y)=>p.evaluate(([x,y])=>{const b=boxOf({x:0,y:0,w:1,h:1});return [b.w*x,b.h*y]},[x,y]);
    const stretchBy = async (side,x,y)=>{const [dx,dy]=await cellsAway(x,y),q=await p.locator(`#handles [data-side="${side}"]`).boundingBox(),a=q.x+q.width/2,b=q.y+q.height/2;await p.mouse.move(a,b);await p.mouse.down();await p.mouse.move(a+dx,b+dy,{steps:8});await p.mouse.up();await settle()};
    await p.evaluate(()=>{const apps=put(tile('apps','glass',['Phone','Camera']),0,8,8,4);set({hand:'right',screens:[[put(tile('music','soft'),0,0,8,3),put(tile('calendar'),0,3,8,3),apps]]});startEditing(apps.id)});
    await settle();await frame('grid');
    // The marks lie exactly on the tile, whatever its rounding, gap, or shape.
    for (const [round,gap,shape] of [[18,7,'card'],[36,16,'card'],[0,0,'card'],[24,7,'round']]) {
      await p.evaluate(([round,gap,shape])=>{const s=structuredClone(state.screens);s[0].find(t=>t.kind==='apps').shape=shape;set({round,gap,screens:s})},[round,gap,shape]);await settle();
      const off = await p.evaluate(()=>{const a=$('#handles').getBoundingClientRect(),b=document.querySelector('.picked .tile').getBoundingClientRect();return Math.max(...['left','top','right','bottom'].map((k,i)=>Math.abs((a[k]-b[k])*(i<2?-1:1)-OUTSIDE)))});
      assert.ok(off<.8,`Frame matches the tile at rounding ${round}, gap ${gap}, ${shape}: ${off}`);
      const marks = await p.evaluate(()=>{const t=document.querySelector('.picked .tile'),b=t.getBoundingClientRect(),R=Math.min(parseFloat(getComputedStyle(t).borderRadius)||0,b.width/2)*(getComputedStyle(t).borderRadius.includes('%')?0:1)||(t.classList.contains('round')?b.width/2:0);
        return [...document.querySelectorAll('#handles [data-side*=" "] path')].map(q=>{const m=q.getPointAtLength(q.getTotalLength()/2).matrixTransform(q.getScreenCTM()),x=Math.min(m.x-b.left,b.right-m.x),y=Math.min(m.y-b.top,b.bottom-m.y);return Math.abs(Math.hypot(R-x,R-y)-R-OUTSIDE)})});
      assert.equal(marks.length,4);
      assert.ok(await p.evaluate(()=>parseFloat(getComputedStyle(document.querySelector('#handles svg')).strokeWidth)/2<OUTSIDE),'The lines stay outside the tile');
      assert.ok(Math.max(...marks)<1.2,`Corner marks follow the curve: ${marks}`);
      await frame('frame-'+round+'-'+shape);
    }
    await p.evaluate(()=>{const s=structuredClone(state.screens);s[0].find(t=>t.kind==='apps').shape='card';set({round:24,gap:7,screens:s})});await settle();
    await stretchBy('right',-3,0);
    assert.deepEqual([await at('apps'),await at('calendar'),await at('music')],[[0,8,5,4],[0,3,8,3],[0,0,8,3]],'Shrinking leaves room and moves nothing else');
    await stretchBy('top',0,-3);
    assert.deepEqual([await at('apps'),await at('calendar')],[[0,5,5,7],[0,3,8,2]],'Stretching over a neighbor makes it give way');
    await stretchBy('bottom left',0,2);
    assert.deepEqual(await at('apps'),[0,5,5,9],'Corners stretch too');
    await p.locator('[data-bar=undo]').click();await p.locator('[data-bar=undo]').click();await settle();
    assert.deepEqual([await at('apps'),await at('calendar')],[[0,8,5,4],[0,3,8,3]],'One drag is one undo step');
    const carryTile = async (kind,x,y)=>{const [dx,dy]=await cellsAway(x,y);await p.evaluate(kind=>pick(screen().find(t=>t.kind===kind).id),kind);const b=await p.evaluate(()=>boxOf(screen().find(t=>t.id===picked)));const X=b.x+b.w*.3,Y=b.y+b.h*.6;await p.mouse.move(X,Y);await p.mouse.down();await p.mouse.move(X+dx,Y+dy,{steps:8})};
    await carryTile('apps',3,2);await p.waitForTimeout(250);await frame('grid-move');await p.mouse.up();await settle();
    assert.deepEqual([await at('apps'),await at('calendar')],[[3,10,5,4],[0,3,8,3]],'A tile stays exactly where it is dropped');
    await carryTile('calendar',0,-3);await p.mouse.up();await settle();
    assert.deepEqual([await at('calendar'),await at('music')],[[0,0,8,3],[0,3,8,3]],'Dropped on another, they trade places');
    // Held at the edge, a widget goes on to the next screen, and all of it is one undo step.
    const lay = ()=>p.evaluate(()=>state.screens.map(s=>s.map(t=>[t.kind,t.x,t.y,t.w,t.h].join())));
    const start = await p.evaluate(()=>{set({screens:[structuredClone(screen()),[put(tile('clock'),0,0,8,4)],Array.from({length:7},(_,i)=>put(tile('battery'),0,i*2,8,2))]});return past.length});
    const three = await lay();
    const toEdge = async side=>{const f=await p.locator('#phone').boundingBox();await p.mouse.move(side>0?f.x+f.width-8:f.x+8,f.y+f.height*.6,{steps:4})};
    await carryTile('calendar',1,0);await toEdge(1);
    await p.waitForFunction(()=>current===1);
    const mid = await p.locator('#phone').boundingBox();
    await p.mouse.move(mid.x+mid.width*.5,mid.y+mid.height*.6,{steps:4});await p.waitForTimeout(700);
    assert.equal(await p.locator('.cell.lifted').count(),1,'The widget travels along');
    await p.mouse.up();await settle();
    const moved2 = await lay();
    assert.ok(!moved2[0].join(' ').includes('calendar')&&moved2[1].some(t=>/^calendar,0,\d+,8,3$/.test(t)),'It lands on the next screen at its own size: '+moved2);
    assert.deepEqual([await p.evaluate(()=>past.length),await p.evaluate(()=>current)],[start+1,1]);
    await p.locator('[data-bar=undo]').click();await settle();
    assert.deepEqual(await lay(),three,'One undo brings it back');
    // A full screen takes nothing and says so; the widget stays with its own screen.
    await p.evaluate(()=>go(1));await settle();
    await carryTile('clock',0,1);await toEdge(1);await p.waitForTimeout(800);
    assert.equal(await p.evaluate(()=>current),1);
    assert.match(await p.locator('#toast').innerText(),/No queda lugar/);
    await p.keyboard.press('Escape');await p.mouse.up();await settle();
    assert.equal((await lay())[2].length,7);
    await p.evaluate(three=>{current=0;set({screens:[state.screens[0]]})},three);await settle();
    await p.mouse.click(...(await p.evaluate(()=>{pick(null);const b=boxOf({x:0,y:8,w:1,h:1});return [b.x+b.w/2,b.y+b.h/2]})));
    assert.ok(await p.locator('#mini').isVisible(),'Tapping an empty place offers what to add');
    await frame('add-menu');
    await p.locator('#mini [data-kind=battery]').click();await settle();
    assert.ok((await at('battery'))[1]>=6&&(await at('battery'))[1]<=8,'It lands near the tap');
    await p.keyboard.press('ArrowDown');await settle();
    await p.keyboard.press('Shift+ArrowDown');await settle();
    assert.equal((await at('battery'))[3],3,'The keyboard moves and stretches as well');
    await p.evaluate(()=>set({hand:'left'}));await settle();
    const wide = (await at('apps'))[2];
    await p.evaluate(()=>pick(screen().find(t=>t.kind==='apps').id));await settle();
    await stretchBy('right',-1,0);
    assert.equal((await at('apps'))[2],wide-1,'Mirrored screens stretch toward the finger too');
    // Older designs land on the grid without overlaps, and their free spaces stay free.
    const moved = await p.evaluate(()=>clean({screens:[{dir:'col',ratio:.3,a:{kind:'music'},b:{dir:'col',ratio:.4,a:{kind:'calendar'},b:{dir:'row',ratio:.88,a:{dir:'col',ratio:.45,a:{kind:'space'},b:{kind:'apps',apps:['Phone']}},b:{kind:'space'}}}}]}).screens[0].map(t=>[t.kind,t.x,t.y,t.w,t.h].join(' ')));
    assert.deepEqual(moved,['music 0 0 8 4','calendar 0 4 8 4','apps 0 11 7 3']);
    assert.ok(await p.evaluate(()=>{for(let k=0;k<200;k++){const any=n=>n&&Math.random()<.75?{dir:Math.random()<.5?'row':'col',ratio:Math.random(),a:any(n-1),b:any(n-1)}:{kind:Math.random()<.2?'space':'battery'};const s=clean({screens:[any(4)]}).screens[0];if(!s.every(t=>fits(s,t)&&t.w>=LEAST_W&&t.h>=LEAST_H))return false}return true}),'Any old design converts cleanly');
    await p.evaluate(()=>{stopEditing();set({hand:'right',screens:DEFAULTS.screens})});await settle();

    // Every built-in wallpaper keeps readable accent and clock colors.
    for (const n of [2,3,4]) {
      await p.locator(`#papers button:nth-child(${n})`).click();
      await p.waitForFunction(()=>!document.querySelector('.reveal'));await settle();
      const ratios = await p.evaluate(()=>{
        const lum=c=>c.map(linear).reduce((t,v,i)=>t+v*[.2126,.7152,.0722][i],0);
        const rgb=h=>h.match(/\w\w/g).map(v=>parseInt(v,16));
        const ratio=(a,b)=>(Math.max(a,b)+.05)/(Math.min(a,b)+.05);
        const a=lum(rgb(theme.accent)),surface=lum(rgb(theme.surface));
        return [ratio(a,lum([21,21,20])),ratio(a,surface),ratio(lum(rgb(theme.ink)),analyses.get(source(state)).top)];
      });
      assert.ok(ratios.every(r=>r>=4.5),`Contrast ${n}: ${ratios}`);
      if(n===4) assert.ok(await p.locator('#dialR').evaluate(e=>getComputedStyle(e).color===getComputedStyle(document.querySelector('.clear')).color),'Corner dots darken on light wallpapers');
      await frame('wallpaper-'+n);
    }

    // Animated wallpapers: still frame drives color, icons follow it, original plays and survives reload.
    const iconColor = ()=>page(0).locator('[data-app=Spotify] svg').evaluate(e=>getComputedStyle(e).color);
    const accent = ()=>p.evaluate(()=>{const e=document.createElement('i');e.style.color=theme.accent;document.body.append(e);const c=getComputedStyle(e).color;e.remove();return c});
    const gif = Buffer.from('R0lGODlhJABOAPAAAAp6OgAAACH/C05FVFNDQVBFMi4wAwEAAAAh+QQAFAAAACwAAAAAJABOAAACN4SPqcvtD6OctNqLs968+w+G4kiW5omm6sq27gvH8kzX9o3n+s73/g8MCofEovGITCqXzKazVAAAIfkEABQAAAAsAAAAACQATgCAIsxmAAAAAjeEj6nL7Q+jnLTai7PevPsPhuJIluaJpurKtu4Lx/JM1/aN5/rO9/4PDAqHxKLxiEwql8yms1QAADs=','base64');
    const webm = Buffer.from(await p.evaluate(()=>new Promise(done=>{
      const c=document.createElement('canvas');c.width=108;c.height=234;
      const ctx=c.getContext('2d'),rec=new MediaRecorder(c.captureStream(30),{mimeType:'video/webm'}),parts=[];
      let n=0;const timer=setInterval(()=>{ctx.fillStyle='#101a80';ctx.fillRect(0,0,108,234);ctx.fillStyle='#3355ff';ctx.fillRect(n++%80,100,40,40)},30);
      rec.ondataavailable=e=>parts.push(e.data);
      rec.onstop=async()=>{clearInterval(timer);const r=new FileReader;r.onload=()=>done(r.result.split(',')[1]);r.readAsDataURL(new Blob(parts))};
      rec.start();setTimeout(()=>rec.stop(),900);
    })),'base64');
    const seen = [];
    await p.locator('[data-icons=color]').click();
    for (const [name,mimeType,buffer,tag] of [['loop.gif','image/gif',gif,'img'],['loop.webm','video/webm',webm,'video']]) {
      await p.locator('#file').setInputFiles({name,mimeType,buffer});
      await p.locator(tag+'.film').waitFor();await settle();
      const [icon,main] = [await iconColor(),await accent()].map(v=>v.match(/\d+/g).map(Number));
      assert.ok(icon.every((v,i)=>Math.abs(v-main[i])<12),`Icons take the wallpaper accent: ${icon} ${main}`);
      seen.push(await accent());
    }
    assert.notEqual(seen[0],seen[1]);
    // The home screen keeps still colors over a video; the app list takes the color of the current frame when it opens.
    await p.locator('[data-icons=frost]').click();
    const rest = [await accent(),await iconColor()], listColor = ()=>p.locator('#results [data-app=Spotify] svg').evaluate(e=>getComputedStyle(e).color.match(/\d+/g).map(Number));
    await p.evaluate(()=>{window.fill0='#20c040';const real=measureColors;measureColors=img=>{const c=document.createElement('canvas');c.width=60;c.height=130;const x=c.getContext('2d');x.fillStyle=fill0;x.fillRect(0,0,60,130);return real(c)}});
    assert.equal(await p.evaluate(()=>state.live),'list');
    await p.waitForTimeout(1500);
    assert.deepEqual([await accent(),await iconColor()],rest,'Home colors never move with the video');
    await p.evaluate(()=>showAll());await settle();
    const [r1,g1,b1] = await listColor();
    assert.ok(g1>r1&&g1>b1,'The list takes the green frame');
    assert.ok(await p.locator('video.film').evaluate(v=>v.paused));
    await p.evaluate(()=>{fill0='#d03020';closeDrawer();showAll()});await settle();
    const [r2,g2] = await listColor();
    assert.ok(r2>g2,'Next time it takes the red frame');
    await p.evaluate(()=>closeDrawer());
    assert.deepEqual([await accent(),await iconColor()],rest);
    await frame('frost-icons-video');
    // A white scene behind a frost tile must not swallow its white text, even though colors stay still.
    await p.locator('[data-finish=frost]').click();
    await p.evaluate(()=>{const c=document.createElement('canvas');c.width=60;c.height=130;const x=c.getContext('2d');x.fillStyle='#fff';x.fillRect(0,0,60,130);const f=document.querySelector('.film'),i=new Image;i.className='film white';i.dataset.id=f.dataset.id;i.src=c.toDataURL();f.after(i)});
    await settle();
    const onWhite = await contrast('white-scene');
    assert.ok(onWhite>=4,`Frost text over a white scene: ${onWhite}`);
    await p.evaluate(()=>document.querySelector('.white').remove());
    await p.locator('[data-finish=own]').click();
    await p.locator('[data-live=all]').click();
    await p.waitForFunction(old=>theme.accent!==old,await p.evaluate(()=>theme.accent));
    await p.locator('[data-live=list]').click();
    assert.equal(await p.locator('#phone').evaluate(e=>{e.scrollLeft=80;return e.scrollLeft}),0,'The screen cannot slide out of place');
    await p.reload();
    await p.locator('video.film').waitFor();
    await p.waitForFunction(()=>{const v=document.querySelector('video.film');return !v.paused&&v.currentTime>0});
    const saving = p.waitForEvent('download');
    await p.locator('#save').click();
    const design = JSON.parse(fs.readFileSync(await (await saving).path()));
    assert.equal(design.mediaName,'loop.webm');
    assert.match(design.image,/^data:image\/jpeg/);
    await p.locator('#restore').setInputFiles(file('a.json','application/json',JSON.stringify({...design,media:'elsewhere'})));
    await p.locator('#toast').filter({hasText:/Sube loop.webm/}).waitFor();
    assert.equal(await p.locator('.film').count(),0);
    await p.locator('#undo').click();
    await p.locator('video.film').waitFor();
    console.log('Launcher OK');

    // Inside the Android app: real apps, live data, and hostile labels stay text.
    const shipped = fs.existsSync('forma-s24fe.json') ? fs.readFileSync('forma-s24fe.json','utf8') : '';
    const n = await browser.newPage({viewport:{width:384,height:832},hasTouch:true,isMobile:true,reducedMotion:'reduce'});
    await n.addInitScript(()=>localStorage.setItem('forma.guided','1'));
    n.on('pageerror', e=>errors.push(e.message));
    await n.addInitScript(design=>{
      window.calls=[];
      const real=['com.samsung.android.dialer/.A|Teléfono','com.sec.android.app.camera/.A|Cámara','com.android.chrome/.A|Chrome','com.google.android.apps.maps/.A|Maps','com.mochy/.A|Mochy','com.brave.browser/.A|Brave','com.android.settings/.A|Ajustes','x.evil/.A|<img src=x onerror=window.pwned=1>','x.num/.A|1Password'];
      const more=Array.from({length:110},(_,i)=>`app.n${i}/.M|${String.fromCharCode(65+i%26)}pp ${i}`);
      window.Native={wallpaperStopped:()=>!!window.stopped,apps:()=>JSON.stringify([...real,...more].map(t=>({id:t.split('|')[0],name:t.split('|')[1]}))),design:()=>design,wallpaperOn:()=>!!window.wallOn,wallpaperPart:(...a)=>{calls.push(['wallpaperPart',...a]);return true},widgetIds:()=>JSON.stringify(window.placed||[]),widgets:()=>JSON.stringify([
        {id:'com.brave.browser/.W1',app:'com.brave.browser',name:'Buscador',about:'',w:4,h:1},{id:'com.brave.browser/.W2',app:'com.brave.browser',name:'Accesos',about:'',w:2,h:2},
        {id:'x.evil/.W',app:'x.evil',name:'<img src=x onerror=window.pwned=2>',about:'',w:2,h:2}]),defaults:()=>JSON.stringify({clock:'app.n1',browser:'com.brave.browser'})};
      for(const k of ['askSound','addWidget','keepWidgets','sizeWidget','touchWidget','chooseWallpaper','seeThrough','wallpaperDone','wallpaperAt','music','musicSeen','widgetsSeen','open','openPlayer','batterySettings','info','playPause','askMusicAccess','toggle','save','bars'])window.Native[k]=(...a)=>calls.push([k,...a]);
    },shipped);
    await n.route('https://forma.local/**', r=>r.fulfill({contentType:'image/png',body:Buffer.alloc(0)}));
    await n.goto(url);
    await n.locator('#palette button').first().waitFor({state:'attached'});
    await n.evaluate(()=>{phoneInsets(34,24,0,32);phoneState({battery:41,charging:true,wifi:true,playing:true,musicAccess:true,title:'<b>Tema</b>',artist:'Banda',silent:false})});
    const first = n.locator('.page').first();
    assert.match(await first.innerText(),/41%/);
    assert.match(await first.innerText(),/<b>Tema<\/b>/);
    assert.match(await first.innerText(),/Próximamente/);
    if (shipped) assert.equal(await n.evaluate(()=>state.keys),JSON.parse(shipped).keys,'The shipped design is the starting point');
    await first.locator('[data-app="com.sec.android.app.camera/.A"]').tap();
    assert.equal(await n.evaluate(()=>calls.find(c=>c[0]==='open')[1]),'com.sec.android.app.camera/.A');
    assert.deepEqual(await n.evaluate(()=>calls.findLast(c=>c[0]==='bars').slice(1)),[false,false],'Status bar follows the design');
    const strip = await n.locator('#strip').boundingBox(), dots = await n.locator('#spaces').boundingBox();
    assert.ok(832-strip.y-strip.height<70&&dots.y>=strip.y+strip.height-3,'Thin bottom strip that does not cover tiles');
    const tapWidget = async (kind,state)=>{
      await n.evaluate(({state})=>{calls.length=0;if(state)phoneState({battery:41,musicAccess:true,...state})},{state});
      const id = await n.evaluate(kind=>leaves(screen()).find(t=>t.kind===kind).id,kind);
      const b = await n.locator(`.cell[data-id="${id}"]`).boundingBox();
      await n.touchscreen.tap(b.x+b.width*.3,b.y+b.height*.25);
      return n.evaluate(()=>calls.filter(c=>c[0]!=='bars').map(c=>c.join(' ')).join());
    };
    assert.equal(await tapWidget('clock'),'open app.n1/.M','The clock opens the alarm app chosen in Android');
    assert.equal(await tapWidget('battery'),'batterySettings');
    assert.equal(await tapWidget('music',{player:'com.mochy',title:'Tema',playing:true}),'open com.mochy/.A','Music opens what is sounding');
    assert.equal(await tapWidget('music',{player:'com.brave.browser',playerIsBrowser:true,title:'Tema',playing:true}),'openPlayer','A browser opens at the tab with the song');
    assert.equal(await tapWidget('music',{player:'',playing:false}),'open com.brave.browser/.A','With silence, the last one used');
    await n.evaluate(()=>{localStorage.removeItem('forma.player');phoneState({battery:41,musicAccess:false})});
    assert.equal(await tapWidget('music',null),'');
    assert.match(await n.locator('#mini').innerText(),/Mochy[\s\S]*Brave[\s\S]*Detectar/);
    await n.waitForTimeout(250);
    await n.screenshot({path:'evidence/native-music.png'});
    await n.locator('[data-detect]').tap();
    assert.ok(await n.evaluate(()=>calls.some(c=>c[0]==='askMusicAccess')));
    await n.emulateMedia({reducedMotion:null});
    const spot = await first.locator('[data-app="com.google.android.apps.maps/.A"]').boundingBox();
    await n.evaluate(()=>{calls.length=0;render()});
    await first.locator('[data-app="com.google.android.apps.maps/.A"]').tap();
    const plate = await n.evaluate(()=>getComputedStyle($('#fill')).clipPath.match(/[\d.]+/g).map(Number));
    assert.ok(plate[3]>spot.x-30&&plate[0]>spot.y-30,'The fill starts at the icon');
    await n.waitForTimeout(700);
    assert.match(await n.evaluate(()=>getComputedStyle($('#fill')).clipPath),/^inset\(0px( |\))/,'It ends covering the screen');
    assert.deepEqual(await n.evaluate(()=>calls.find(c=>c[0]==='open')),['open','com.google.android.apps.maps/.A']);
    await n.evaluate(()=>clearFill());
    await n.emulateMedia({reducedMotion:'reduce'});
    await n.evaluate(()=>render());
    await first.locator('[data-act=play]').tap();
    assert.ok(await n.evaluate(()=>calls.some(c=>c[0]==='playPause')));
    // The camera takes the top 34px: headings of every full-screen step start below it.
    await n.evaluate(()=>startGuide());
    assert.ok((await n.locator('#guide .steps').boundingBox()).y>=34&&(await n.locator('#guide .word').boundingBox()).y>=34,'The guide clears the camera');
    await n.evaluate(()=>{$('#guide').hidden=true;tileApps(leaves(screen()).find(t=>t.kind==='apps').id)});
    assert.ok((await n.locator('#picker h3').boundingBox()).y>=34);
    await n.locator('[data-end=no]').tap();
    await n.evaluate(()=>showAll());
    assert.equal(await n.locator('#results button').count(),119);
    assert.ok((await n.locator('#letter').boundingBox()).height<40,'Small heading leaves room for apps');
    const firstButton = await n.locator('#results button').first().elementHandle();
    await n.evaluate(()=>{closeDrawer();showAll()});
    assert.ok(await firstButton.evaluate(e=>e.isConnected),'Reopening reuses the loaded icons');
    await n.locator('#results').evaluate(e=>e.scrollTop=0);
    assert.ok((await n.locator('#results button').first().boundingBox()).y>=(await n.locator('#results').boundingBox()).y-1,'The first app is reachable');
    assert.equal(await n.evaluate(()=>window.pwned),undefined);
    const k = await n.locator('#dialR').boundingBox();
    assert.ok(832-k.y-k.height>=32,'Corner keys stay above the Android home gesture');
    await n.evaluate(()=>phoneBack());
    assert.equal(await n.locator('#drawer').isVisible(),false);
    await n.mouse.move(340,k.y+20);await n.mouse.down();await n.mouse.move(250,k.y-90,{steps:4});
    assert.equal(await n.locator('#arc span').count(),27);
    const spots = await n.locator('#arc span').evaluateAll(a=>a.map(e=>[e.offsetLeft,e.offsetTop]));
    assert.ok(spots.every(([x,y])=>x>=-4&&y>0),'The whole alphabet fits');
    await n.waitForTimeout(300);
    await n.screenshot({path:'evidence/native-dial.png'});
    await n.mouse.up();
    await n.evaluate(()=>phoneHome());
    await n.evaluate(()=>{const keep=JSON.parse(Native.apps()).filter(a=>!a.id.startsWith('com.android.chrome'));Native.apps=()=>JSON.stringify(keep);phoneApps()});
    assert.equal(await n.locator('#strip [data-app^="com.android.chrome"]').count(),0,'Uninstalled apps leave their tile');
    await n.screenshot({path:'evidence/native.png'});
    // The cover colors its own tile and nothing else, and a new song changes the tile in place.
    await n.evaluate(()=>{const c=document.createElement('canvas');c.width=c.height=64;const x=c.getContext('2d');x.fillStyle='#d8202a';x.fillRect(0,0,64,64);x.fillStyle='#fff';x.fillRect(20,20,24,24);const red=c.toDataURL(),real=load;load=src=>real(/\/art\//.test(src)?red:src)});
    const homeAccent = await n.evaluate(()=>theme.accent);
    await n.evaluate(()=>{window.tile0=document.querySelector('#strip .beat');phoneState({battery:41,musicAccess:true,playing:true,title:'Roja',artist:'X',art:3,player:'com.mochy'})});
    await n.waitForFunction(()=>song.accent);
    const [tileAccent,phoneAccent,same,words] = await n.evaluate(()=>{const t=document.querySelector('#strip .tile:has(.music)');return [t.style.getPropertyValue('--accent'),theme.accent,tile0.isConnected,t.innerText]});
    const [cr,cg] = tileAccent.match(/\w\w/g).map(v=>parseInt(v,16));
    assert.ok(cr>cg+40,'The tile takes the red of the cover');
    assert.equal(phoneAccent,homeAccent);
    assert.ok(same&&/Roja/.test(words),'The same tile, with the new song');
    await n.evaluate(()=>{startEditing(screen().find(t=>t.kind==='music').id);styleTile(picked)});
    await n.locator('[data-look=cover]').first().tap();await n.waitForTimeout(500);
    await n.screenshot({path:'evidence/native-cover.png'});
    const fine = await n.evaluate(()=>Math.max(...[...song.cover.made.values()].map(c=>c.rows)));
    assert.ok(fine>=36,'The cover has enough dots to be recognized: '+fine);
    assert.ok(await n.evaluate(()=>{const b=document.querySelector('#strip .beat'),x=b.getContext('2d'),q=(u,v)=>{const s=Math.min(b.width,b.height),d=x.getImageData((b.width-s)/2+s*u-6,(b.height-s)/2+s*v-6,12,12).data;let r=0,g=0,a=0;for(let i=0;i<d.length;i+=4){r+=d[i]*d[i+3];g+=d[i+1]*d[i+3];a+=d[i+3]}return [r/a,g/a]},[R,G]=q(.12,.12),[r,g]=q(.5,.5);return R>G+80&&g>r-40}),'Its parts keep their own colors');
    await n.locator('[data-hear]').tap();
    assert.ok(await n.evaluate(()=>calls.some(c=>c[0]==='askSound')));
    // The cover rests while the phone hears nothing, as when the music plays on a computer, and wakes with the first sound.
    await n.emulateMedia({reducedMotion:'no-preference'});
    await n.evaluate(()=>{stopEditing();dance()});
    await n.waitForFunction(()=>playing&&!ticking,null,{timeout:6000});
    assert.deepEqual(await n.evaluate(async()=>{const b=document.querySelector('#strip .beat'),a=b.toDataURL();sound(Array.from({length:16},(_,i)=>i<4?.9:.1));const awake=ticking;await new Promise(r=>setTimeout(r,300));return [awake,a!==b.toDataURL()]}),[true,true]);
    await n.waitForFunction(()=>playing&&!ticking,null,{timeout:6000});
    await n.emulateMedia({reducedMotion:'reduce'});
    await n.evaluate(()=>{phoneState({battery:41,musicAccess:true,playing:false,title:'',artist:'',art:0,player:''})});
    assert.ok(await n.evaluate(()=>!!song.cover),'The cover does not blink while the next one arrives');
    await n.waitForTimeout(1700);
    assert.equal(await n.evaluate(()=>document.querySelector('#strip .tile:has(.music)').style.getPropertyValue('--accent')),'');

    // Widgets from other apps: viewer, placing, live picture, touches, scrolling, and letting go.
    const host = await n.evaluate(()=>{const t=leaves(screen()).find(t=>t.kind==='battery').id;startEditing(t);return t});
    await n.locator('[data-tool=kind]').tap();
    await n.locator('#mini [data-kind=host]').tap();
    assert.equal(await n.locator('#shelf details').count(),2);
    await n.locator('#shelf details[data-app="com.brave.browser"] summary').tap();
    assert.equal(await n.locator('#shelf details[open] .offer').count(),2);
    await n.waitForTimeout(200);
    await n.screenshot({path:'evidence/native-shelf.png'});
    await n.locator('#shelf .field').fill('buscador');
    assert.equal(await n.locator('#shelf .offer').count(),1);
    await n.locator('#shelf .offer').tap();
    assert.ok(await n.evaluate(()=>calls.some(c=>c.join()==='addWidget,com.brave.browser/.W1')));
    await n.evaluate(()=>{window.placed=[7];widgetReady(7,'Buscador',4,2);widgetChanged(7,3,false)});
    assert.equal(await n.locator(`.cell[data-id="${host}"] .tile`).evaluate(e=>getComputedStyle(e).overflow),'hidden','Widgets from other apps follow the rounded corners');
    await n.locator('[data-bar=done]').tap();await n.waitForTimeout(400);
    assert.ok(await n.evaluate(()=>calls.some(c=>c[0]==='sizeWidget'&&c[1]===7&&c[2]>40&&c[3]>40)),'Android learns the real size');
    const hosted = n.locator(`.cell[data-id="${host}"]`), hb = await hosted.boundingBox();
    await n.evaluate(()=>calls.length=0);
    await n.touchscreen.tap(hb.x+40,hb.y+30);
    const touches = await n.evaluate(()=>calls.filter(c=>c[0]==='touchWidget'));
    assert.deepEqual(touches.map(t=>t[2]),[0,1]);
    assert.ok(touches[0][3]>25&&touches[0][3]<41&&touches[0][4]>15&&touches[0][4]<31,'Touches keep their place inside the widget');
    await n.evaluate(()=>{shots[7].scroll=true;calls.length=0});
    await n.mouse.move(hb.x+40,hb.y+hb.height-15);await n.mouse.down();await n.mouse.move(hb.x+40,hb.y+10,{steps:5});await n.mouse.up();
    assert.equal(await n.locator('#drawer').isVisible(),false,'A list inside a widget scrolls instead of opening the apps');
    const strokes = await n.evaluate(()=>calls.filter(c=>c[0]==='touchWidget').map(c=>c[2]));
    assert.ok(strokes[0]===0&&strokes.includes(2)&&strokes.at(-1)===1);
    assert.equal(await n.evaluate(()=>clean(JSON.parse(JSON.stringify(state))).screens.flat().find(t=>t.kind==='host').widget),7);
    await n.evaluate(()=>{window.placed=[];phoneApps()});
    assert.equal(await n.evaluate(()=>state.screens.flat().some(t=>t.kind==='host')),false,'A widget whose app is gone leaves a free space');
    assert.equal(await n.evaluate(()=>window.pwned),undefined);

    // A widget added to an empty place takes the proportions its app asked for.
    await n.evaluate(()=>{set({screens:[[]]});current=0;startEditing();adding={near:{x:0,y:2}};window.placed=[9];widgetReady(9,'Pinterest',2,3)});
    assert.deepEqual(await n.evaluate(()=>screen().map(t=>[t.kind,t.y,t.w,t.h])),[['host',2,4,6]]);
    await n.evaluate(()=>stopEditing());

    // A still wallpaper is blurred once, so nothing has to blur it again on every frame.
    await n.evaluate(()=>set({screens:[[put(tile('battery'),0,0,4,3),put(tile('apps','frost',['Phone']),0,3,8,3)]]}));
    await n.waitForFunction(()=>phone.classList.contains('still'));
    assert.deepEqual(await n.evaluate(()=>[...document.querySelectorAll('#strip .tile')].map(t=>{const c=getComputedStyle(t);return [c.backdropFilter,c.backgroundImage.includes('data:image/jpeg'),!!t.style.getPropertyValue('--hw')]})),[['none',true,true],['none',true,true]]);

    // Frost labels keep 4.5:1 wherever they fall, even when the wallpaper is half white and half black.
    const before = await n.evaluate(()=>JSON.stringify(state)), low = {};
    for (const [name,rows] of Object.entries({split:[['#fff',0,.564],['#111',.564,1]],flipped:[['#111',0,.5],['#fff',.5,1]],gray:[['#909090',0,1]],magenta:[['#ff00ff',0,1]],red:[['#ff4040',0,1]],yellow:[['#ffe000',0,1]],lime:[['#20e040',0,1]],cyan:[['#00d0ff',0,1]],blue:[['#2030ff',0,1]],violet:[['#9040ff',0,1]],clash:[['#ff00ff',0,.4],['#00ff60',.4,.7],['#2030ff',.7,1]],white:[['#fff',0,1]],black:[['#000',0,1]],stripes:Array.from({length:10},(_,i)=>[i%2?'#fff':'#000',i/10,(i+1)/10])})) {
      await n.evaluate(async rows=>{
        const c=document.createElement('canvas');c.width=390;c.height=844;const x=c.getContext('2d');
        for(const [color,a,b] of rows){x.fillStyle=color;x.fillRect(0,a*844,390,(b-a)*844+1)}
        set({...DEFAULTS,finish:'frost',shade:0,image:c.toDataURL(),media:null,wallpaper:'custom'});await paint();
        for(let i=0;i<50&&soften.of!==source(state)+0;i++)await new Promise(r=>setTimeout(r,20));
      },rows);
      await n.waitForTimeout(900);
      const spots = await n.evaluate(()=>[...document.querySelectorAll('#strip .page:first-child .tile.frost :is(.app,.text b,.text span)')].filter(e=>e.innerText).map(e=>{const r=document.createRange();r.selectNodeContents(e.querySelector('.app>span:last-child')||e);const b=[...r.getClientRects()].at(-1);return b&&[b.x,b.y,b.width,b.height,getComputedStyle(e).color,e.innerText]}).filter(b=>b&&b[2]>4));
      await n.evaluate(()=>document.head.append(Object.assign(document.createElement('style'),{id:'hidden',textContent:'.tile :is(span,b,svg,canvas,i){opacity:0!important}'})));
      const shot = (await n.screenshot()).toString('base64');
      await n.evaluate(()=>document.querySelector('#hidden').remove());
      low[name] = await n.evaluate(async({shot,spots})=>{
        const img=await load('data:image/png;base64,'+shot),c=document.createElement('canvas');c.width=img.width;c.height=img.height;const x=c.getContext('2d');x.drawImage(img,0,0);
        const k=img.width/innerWidth,lin=v=>(v/=255)<=.04045?v/12.92:((v+.055)/1.055)**2.4,lum=(r,g,b)=>.2126*lin(r)+.7152*lin(g)+.0722*lin(b);let least=99,where='';
        for(const [X,Y,W,H,color,text] of spots){
          const ink=lum(...color.match(/[\d.]+/g).map(Number)),px=x.getImageData(X*k,Y*k,Math.max(1,W*k),Math.max(1,H*k)).data;
          for(let i=0;i<px.length;i+=4){const l=lum(px[i],px[i+1],px[i+2]),r=(Math.max(l,ink)+.05)/(Math.min(l,ink)+.05);if(r<least){least=r;where=text}}
        }
        return [+least.toFixed(2),where,spots.length];
      },{shot,spots});
    }
    if(process.env.SHOW)console.log(low);
    assert.ok(Object.values(low).every(([ratio,,count])=>ratio>=4.5&&count>4),'Frost text stays readable: '+JSON.stringify(low));
    await n.evaluate(s=>set(JSON.parse(s)),before);

    // Recents: nothing is sent until the user asks, and Android has the last word.
    assert.equal(await n.evaluate(()=>calls.some(c=>c[0]==='wallpaperPart')),false);
    await n.evaluate(()=>{calls.length=0;customize('appearance')});
    await n.locator('#system').tap();
    await n.waitForFunction(()=>calls.some(c=>c[0]==='chooseWallpaper'));
    assert.deepEqual(await n.evaluate(()=>calls.filter(c=>/^wallpaper|^choose/.test(c[0])).map(c=>c[0])),['wallpaperPart','wallpaperDone','chooseWallpaper']);
    await n.evaluate(()=>{window.wallOn=true;drawSystem();calls.length=0});
    assert.equal(await n.locator('#system').isVisible(),false);
    await n.locator('#papers button').nth(2).tap();
    await n.waitForFunction(()=>calls.some(c=>c[0]==='wallpaperDone'),null,{timeout:4000}); // later changes follow by themselves
    await n.evaluate(()=>closeSheet());

    // One video for the whole phone: with Android playing it, the page plays none and shows glass from tiny pictures.
    const clip = webm;
    await n.emulateMedia({reducedMotion:'no-preference'});
    await n.evaluate(()=>{calls.length=0;set({screens:[[put(tile('battery'),0,0,4,3),put(tile('clock','clear'),0,4,8,3)]]})});
    await n.locator('#file').setInputFiles({name:'loop.webm',mimeType:'video/webm',buffer:clip});
    await n.waitForFunction(()=>through());
    assert.equal(await n.locator('video').count(),0,'No second player');
    assert.ok(await n.evaluate(()=>calls.some(c=>c[0]==='wallpaperPart'&&c[1]===true)&&calls.some(c=>c.join()==='seeThrough,true')));
    await n.evaluate(()=>{const c=document.createElement('canvas');c.width=36;c.height=78;const x=c.getContext('2d');x.fillStyle='#c02020';x.fillRect(0,0,36,78);seen(c.toDataURL())});
    await n.waitForFunction(()=>phone.style.getPropertyValue('--haze'));
    const glass = await n.evaluate(()=>{const t=getComputedStyle(document.querySelector('.tile.glass'));return [t.backdropFilter,t.backgroundImage.includes('data:'),getComputedStyle(phone).backgroundColor,getComputedStyle($('#paper')).display]});
    assert.deepEqual(glass,['none',true,'rgba(0, 0, 0, 0)','none']);
    // Drawing the page again, as on every start, must not bring a second player back.
    assert.equal(await n.evaluate(async()=>{settleFilm.of=sent='';await paint();return document.querySelectorAll('video').length}),0,'No second player after a redraw');
    // Two videos chosen in a row: Android ends up with the last one, never with the first under the name of the second.
    await n.evaluate(async()=>{calls.length=0;for(const id of ['one','two']){keepMedia(id,new Blob([id],{type:'video/webm'}));set({media:id});await paint()}});
    await n.waitForFunction(()=>through());
    assert.equal(await n.evaluate(()=>atob(calls.filter(c=>c[0]==='wallpaperPart'&&c[1]).at(-1)[2])),'two');
    assert.equal(await n.locator('video').count(),0,'No second player after a quick change');
    // Free text follows the part of the scene behind it.
    const inks = [];
    for (const color of ['#101010','#fafafa']) {
      await n.evaluate(color=>new Promise(ok=>{const c=document.createElement('canvas');c.width=36;c.height=78;const x=c.getContext('2d');x.fillStyle=color;x.fillRect(0,0,36,78);seen(c.toDataURL());setTimeout(ok,200)}),color);
      inks.push(await n.evaluate(()=>getComputedStyle(document.querySelector('#strip .tile.clear')).color));
    }
    assert.deepEqual(inks,['rgb(255, 255, 255)','rgb(22, 21, 19)']);
    // Android stopped the wallpaper: one notice, with the button that puts it back.
    await n.evaluate(()=>{window.stopped=true;calls.length=0;warnStopped(0)});
    await n.locator('#toast button').tap();
    await n.waitForFunction(()=>calls.some(c=>c[0]==='chooseWallpaper'));
    await n.evaluate(()=>{$('#toast').hidden=true;warnStopped(0)});await n.waitForTimeout(100);
    assert.equal(await n.locator('#toast').isVisible(),false,'It does not insist');
    await n.evaluate(()=>{window.stopped=false});
    // Android drops the wallpaper: the page shows the video itself, and hands it back when the wallpaper returns.
    assert.deepEqual(await n.evaluate(()=>{window.wallOn=false;wallpaperMoved();return [through(),document.querySelectorAll('video.film').length,$('#system').hidden]}),[false,1,false]);
    assert.deepEqual(await n.evaluate(()=>{window.wallOn=true;wallpaperMoved();return [through(),document.querySelectorAll('video.film').length,$('#system').hidden]}),[true,0,true]);
    await n.locator('#papers button').first().evaluate(b=>b.click());
    await n.waitForFunction(()=>!through()&&calls.at(-1)&&calls.some(c=>c.join()==='seeThrough,false'));
    assert.equal(await n.evaluate(()=>getComputedStyle($('#paper')).display),'block');
    // Android suspends the page's own video after a while in another app. Back home it has to move again.
    await n.evaluate(()=>{window.wallOn=false;wallpaperMoved()});
    await n.locator('#file').setInputFiles({name:'loop.webm',mimeType:'video/webm',buffer:clip});
    await n.waitForFunction(()=>{const v=document.querySelector('video.film');return v&&!v.paused&&v.readyState>2});
    const runs = ()=>n.waitForFunction(()=>{const v=document.querySelector('video.film'),t=v?.currentTime;return v&&!v.paused&&new Promise(ok=>setTimeout(()=>ok(v.currentTime!==t),150))},null,{timeout:5000});
    await n.evaluate(()=>{document.querySelector('video.film').pause();document.dispatchEvent(new Event('visibilitychange'))});
    await runs();
    // Even when the old player says it plays and never moves.
    await n.evaluate(()=>{const v=document.querySelector('video.film');v.pause();v.play=()=>Promise.resolve();v.id='stuck';document.dispatchEvent(new Event('visibilitychange'))});
    await n.waitForFunction(()=>!document.querySelector('#stuck'));await runs();
    await n.evaluate(()=>{set({wallpaper:0,media:null});window.wallOn=true;wallpaperMoved()});
    // First time: choosing a video goes straight to Android's own confirmation.
    await n.evaluate(()=>{window.wallOn=false;ours=false;localStorage.removeItem('forma.system');calls.length=0});
    await n.locator('#file').setInputFiles({name:'loop2.webm',mimeType:'video/webm',buffer:clip});
    await n.waitForFunction(()=>calls.some(c=>c[0]==='chooseWallpaper'));
    assert.equal(await n.locator('video.film').count(),1,'Until it is confirmed, the page plays it');
    // Hosted widgets on another screen, or under the app list, are not photographed again.
    const watched = ()=>n.evaluate(()=>calls.filter(c=>c[0]==='widgetsSeen').at(-1)?.[1]);
    await n.evaluate(()=>{window.placed=[4,5];set({screens:[[{...put(tile('host'),0,0,4,3),widget:4}],[{...put(tile('host'),0,0,4,3),widget:5}]]});go(1)});
    assert.equal(await watched(),'[5]');
    await n.evaluate(()=>openDrawer());assert.equal(await watched(),'[]');
    await n.evaluate(()=>{closeDrawer();go(0)});assert.equal(await watched(),'[4]');
    // Nothing listens on a screen without music.
    assert.equal(await n.evaluate(()=>placeMusic.seen),false);
    // Android draws the music with the formulas of the page: the same dots, look by look.
    const java = fs.readFileSync('android/app/src/main/java/dev/forma/launcher/Beat.java','utf8');
    const glsl = name=>[...java.match(new RegExp('String '+name+' = ([\\s\\S]*?);\\n'))[1].matchAll(/"((?:[^"\\]|\\.)*)"/g)].map(m=>JSON.parse('"'+m[1]+'"')).join('');
    const drift = await n.evaluate(({vertex,fragment})=>{
      const W=300,H=180,D=2,t=5.3,e=.9,levels=Array.from({length:16},(_,i)=>.5+.45*Math.sin(i*1.7));
      heard=levels;heardAt=performance.now()+1e6;
      const made=()=>Object.assign(document.createElement('canvas'),{width:W*D,height:H*D}),g=made(),gl=g.getContext('webgl2',{premultipliedAlpha:true,preserveDrawingBuffer:true}),program=gl.createProgram();
      for(const [kind,code] of [[gl.VERTEX_SHADER,vertex],[gl.FRAGMENT_SHADER,fragment]]){const s=gl.createShader(kind);gl.shaderSource(s,code);gl.compileShader(s);if(!gl.getShaderParameter(s,gl.COMPILE_STATUS))throw Error(gl.getShaderInfoLog(s));gl.attachShader(program,s)}
      gl.linkProgram(program);gl.useProgram(program);
      gl.bindBuffer(gl.ARRAY_BUFFER,gl.createBuffer());gl.bufferData(gl.ARRAY_BUFFER,new Float32Array([-1,-1,1,-1,-1,1,1,1]),gl.STATIC_DRAW);
      const at=gl.getAttribLocation(program,'at'),u=x=>gl.getUniformLocation(program,x);gl.enableVertexAttribArray(at);gl.vertexAttribPointer(at,2,gl.FLOAT,false,0,0);
      const out={},px=new Uint8ClampedArray(72*72*4).map((_,i)=>i%4===3?255:(i*37%256+(i>>7)*3)%256);
      gl.bindTexture(gl.TEXTURE_2D,gl.createTexture());gl.texImage2D(gl.TEXTURE_2D,0,gl.RGBA,72,72,0,gl.RGBA,gl.UNSIGNED_BYTE,new Uint8Array(px));
      for(const f of [gl.TEXTURE_MIN_FILTER,gl.TEXTURE_MAG_FILTER])gl.texParameteri(gl.TEXTURE_2D,f,gl.NEAREST);
      const kept=song.cover;
      [...Object.keys(LOOKS),'picture'].forEach((look,i)=>{
        song.cover=look==='picture'?{n:72,px,made:new Map}:null;
        const [want,unit]=LOOKS[look]||LOOKS.cover,step=Math.max(H/want,W/72),q=unit/want,down=Math.max(1,Math.floor(H/step)),across=Math.max(1,Math.floor(W/step));
        gl.viewport(0,0,W*D,H*D);gl.uniform2f(u('area'),W*D,H*D);gl.uniform2f(u('start'),(W-(across-1)*step)/2*D,(H-(down-1)*step)/2*D);gl.uniform2f(u('cells'),(across-1)*q+1,(down-1)*q+1);gl.uniform2f(u('dots'),across,down);
        gl.uniform1f(u('step'),step*D);gl.uniform1f(u('q'),q);gl.uniform1f(u('t'),t);gl.uniform1f(u('e'),e);gl.uniform1f(u('rows'),Math.min(72,Math.max(24,Math.round(H/2.2))));gl.uniform1i(u('look'),i);
        gl.uniform3f(u('color'),1,.6,.3);gl.uniform3f(u('song'),song.a,song.b,song.c);gl.uniform1fv(u('level'),levels);gl.uniform1fv(u('drop'),Array.from({length:73},(_,i)=>Math.abs(Math.sin(i*91.7)*437.5)%1));gl.drawArrays(gl.TRIANGLE_STRIP,0,4);
        const page=made(),x=page.getContext('2d');x.setTransform(D,0,0,D,0,0);paintLook(x,look==='picture'?'cover':look,W,H,t,e,'rgb(255 153 76.5)',1);
        const flat=c=>{const f=made().getContext('2d');f.fillStyle='#204060';f.fillRect(0,0,W*D,H*D);f.drawImage(c,0,0);return f.getImageData(0,0,W*D,H*D).data},a=flat(page),b=flat(g);
        let sum=0;for(let k=0;k<a.length;k++)sum+=Math.abs(a[k]-b[k]);
        out[look]=+(sum/(a.length*.75)).toFixed(2);
      });
      song.cover=kept;heardAt=-1e9;heard=[];
      return out;
    },{vertex:glsl('VERTEX'),fragment:glsl('FRAGMENT')});
    assert.ok(Object.keys(drift).length===8&&Object.entries(drift).every(([k,v])=>v<(k==='picture'?8:2)),'Android and the page draw the same music: '+JSON.stringify(drift));
    if(process.env.SHOW)console.log(drift);
    console.log('Native OK');

    // First run: the guide builds the first draft and then teaches each gesture on the real screen.
    const f = await open({guide:true,viewport:{width:384,height:832},hasTouch:true,isMobile:true});
    const next = ()=>f.locator('[data-g=next]').tap(), card = ()=>f.locator('#coach b').innerText();
    await next();
    await f.locator('[data-g-paper="1"]').tap();
    await next();
    await f.locator('[data-g-set=hand][data-v=left]').tap();
    await f.locator('[data-g-set=keys][data-v=hidden]').tap();
    await next();
    await f.locator('#guide [data-app=Spotify]').tap();
    await f.locator('#guide [data-app=Telegram]').tap();
    await f.screenshot({path:'evidence/guide-apps.png'});
    await next();
    await f.locator('[data-g-widget=battery]').tap();
    await f.locator('[data-g-widget=toggles]').tap();
    await next();await f.waitForTimeout(700);
    const made = await f.evaluate(()=>({hand:state.hand,keys:state.keys,wallpaper:state.wallpaper,kinds:state.screens.map(s=>leaves(s).map(t=>t.kind)),apps:state.screens.flat().flatMap(t=>t.apps)}));
    assert.deepEqual([made.hand,made.keys,made.wallpaper],['left','hidden',1]);
    assert.ok(made.apps.includes('Telegram')&&!made.apps.includes('Spotify'));
    assert.ok(made.kinds[0].includes('music')&&made.kinds[0].includes('toggles')&&!made.kinds[0].includes('battery'));
    await f.screenshot({path:'evidence/guide-practice.png'});
    assert.match(await card(),/pantalla/);
    const sweep = async (a,b)=>{await f.mouse.move(...a);await f.mouse.down();await f.mouse.move(...b,{steps:6});await f.mouse.up();await f.waitForTimeout(700)};
    await sweep([300,500],[90,500]);
    assert.match(await card(),/todas tus apps/);
    await sweep([200,600],[200,400]);
    assert.match(await card(),/rápido/);
    await f.locator('#close').tap();
    const c = await f.locator('#dialL').boundingBox();
    await sweep([45,c.y+20],[150,c.y-80]);
    assert.match(await card(),/Mueve/);
    await f.locator('#close').tap();
    for (let i=0;i<2;i++) await f.locator('[data-coach]').tap();
    assert.equal(await f.locator('#coach').isVisible(),false);
    await f.reload();
    await f.locator('#palette button').first().waitFor({state:'attached'});
    assert.equal(await f.locator('#guide').isVisible(),false,'The guide shows only once');
    console.log('Guide OK');
    assert.deepEqual(errors,[]);
  } finally {await browser.close()}
})().catch(e=>{console.error(e);process.exitCode=1});
