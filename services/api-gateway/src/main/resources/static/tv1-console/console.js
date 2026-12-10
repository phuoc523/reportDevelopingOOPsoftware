'use strict';
const $ = id => document.getElementById(id);
const root = '/api/platform/tv1-console';
let token = null, active = 'overview', page = 0, pages = 0, epoch = 0;
let previousMetrics = null, appliedFilters = new URLSearchParams();
let loadController = null, loggingOut = false;
const descriptions = {overview:'Theo dõi tài khoản, thương hiệu và hoạt động đăng nhập trong 24 giờ.',audit:'Tra cứu sự kiện bảo mật, phân trang và xuất dữ liệu theo bộ lọc đã áp dụng.',policies:'Cấu hình xác thực và bộ nhớ đệm hiện hành.',health:'Trạng thái dịch vụ và số liệu Gateway từ Prometheus.'};
const names = {overview:'Tổng quan bảo mật',audit:'Nhật ký & CSV',policies:'Chính sách hiện hành',health:'Giám sát nền tảng'};
function notice(text) { $('message').textContent = text; }
function clearSession() {
  epoch++; loadController?.abort(); loadController = null; $('reload').disabled = false; token = null; previousMetrics = null; appliedFilters = new URLSearchParams(); $('workspace').hidden = true; $('login').hidden = false; $('login-brand').hidden = false; $('login').after($('message'));
  $('logout').hidden = true; $('identity').textContent = ''; $('avatar').textContent = '';
  for (const id of ['overview','policies','health','rows']) $(id).replaceChildren();
  $('audit-count').textContent = ''; $('page-label').textContent = '';
  $('filters').reset(); page = 0; pages = 0; active = 'overview';
}
async function request(path, options = {}, auth = true) {
  const headers = new Headers(options.headers || {});
  const requestToken = auth ? token : null;
  if (requestToken) headers.set('Authorization', 'Bearer ' + requestToken);
  const res = await fetch(path, {...options, headers, cache:'no-store', credentials:'omit', redirect:'error'});
  if (!res.ok) {
    if (requestToken && requestToken === token && res.status === 401) { clearSession(); notice('Phiên đăng nhập đã hết hiệu lực.'); }
    throw new Error('HTTP ' + res.status + (res.status === 429 ? ' — quá giới hạn truy cập; thử lại sau.' : ''));
  }
  return res;
}
async function json(path, options = {}) { return (await request(path, options)).json(); }
function metric(container, label, value) {
  const card = document.createElement('div'); card.className = 'metric';
  const title = document.createElement('span'); title.textContent = label;
  const val = document.createElement('strong'); val.textContent = value ?? 'Chưa có dữ liệu';
  if (String(val.textContent).length > 18) val.className = 'compact';
  card.append(title,val); container.append(card);
}
function cards(id, entries) {
  const box = document.createElement('div'); box.className = 'metrics';
  for (const [label,value] of entries) metric(box,label,value);
  $(id).replaceChildren(box);
}
function note(id, text) {
  const p = document.createElement('p'); p.className = 'panel-note'; p.textContent = text; $(id).append(p);
}
function duration(ms) {
  if (!Number.isFinite(ms) || ms < 0) return 'Không khả dụng';
  if (ms % 3600000 === 0) return ms/3600000+' giờ';
  if (ms % 60000 === 0) return ms/60000+' phút';
  return ms/1000+' giây';
}
function params() {
  const result = new URLSearchParams(appliedFilters);
  result.set('page',String(page)); result.set('size','25'); return result;
}
async function load() {
  if (!token || loggingOut) return;
  loadController?.abort();
  const controller = new AbortController(); loadController = controller;
  const options = {signal:controller.signal};
  const current = ++epoch, selected = active;
  $('reload').disabled = true;
  notice('Đang tải dữ liệu…');
  if (selected === 'audit') { $('export').disabled = true; $('prev').disabled = true; $('next').disabled = true; }
  try {
    if (selected === 'overview') {
      const d = await json(root+'/overview',options); if (current !== epoch) return;
      cards('overview',[['Tài khoản',d.accounts],['Thương hiệu',d.tenants],['Đăng nhập thành công / 24h',d.loginSuccess24h],['Đăng nhập thất bại / 24h',d.loginFailure24h]]);
      note('overview','Cập nhật: '+new Date(d.measuredAt).toLocaleString('vi-VN')+' · Số lượt đăng nhập lấy từ Audit Log.');
    } else if (selected === 'policies') {
      const d = await json(root+'/policies',options); if (current !== epoch) return;
      cards('policies',[['Tenant Cache',d.tenantCacheEnabled?'Bật':'Tắt'],['Cache TTL',d.tenantCacheTtlSeconds+' giây'],['Thời hạn JWT',duration(d.jwtExpirationMs)],['Đăng xuất','Thu hồi mọi phiên'],['Giới hạn đăng nhập','8 lượt / 5 phút']]);
      note('policies','Giới hạn tính cả lượt đăng nhập thành công. Chỉ đọc; refresh token và thu hồi từng phiên chưa hỗ trợ.');
    } else if (selected === 'audit') {
      const d = await json('/api/audit/search?'+params(),options); if (current !== epoch) return;
      pages = d.totalPages; $('audit-count').textContent = d.totalElements+' bản ghi phù hợp';
      $('rows').replaceChildren();
      for (const item of d.items) {
        const tr = document.createElement('tr');
        for (const v of [new Date(item.occurredAt).toLocaleString('vi-VN'),item.tenantId,item.actorId,item.action,[item.targetType,item.targetId].filter(Boolean).join(' / '),item.outcome]) {
          const td = document.createElement('td'); td.textContent = v ?? '—';
          if (tr.children.length===5 && (v==='SUCCESS'||v==='FAILURE')) td.className=v==='SUCCESS'?'result-success':'result-failure';
          tr.append(td);
        }
        $('rows').append(tr);
      }
      $('page-label').textContent = pages ? (page+1)+' / '+pages : 'Không có trang';
      $('prev').disabled = page===0; $('next').disabled = page+1>=pages; $('export').disabled = d.items.length===0;
    } else {
      const checks = await Promise.allSettled([
        request('/actuator/health',options,false).then(r=>r.json()),
        request('/api/auth/health',options,false).then(r=>r.text()),
        request('/actuator/prometheus',options,false).then(r=>r.text())
      ]);
      if (current !== epoch) return;
      const [gateway,identity,metrics] = checks;
      const entries = [['Gateway',gateway.status==='fulfilled'?gateway.value.status:'Không khả dụng'],['Identity',identity.status==='fulfilled'&&identity.value.trim()==='Identity Service is running'?'Đang chạy':'Không xác nhận']];
      const currentMetrics = metrics.status==='fulfilled' ? Tv1Metrics.parse(metrics.value) : null;
      const delta = Tv1Metrics.interval(previousMetrics,currentMetrics);
      previousMetrics = currentMetrics;
      entries.push(['Request từ lúc khởi động',currentMetrics?currentMetrics.count:'Không khả dụng']);
      entries.push(['Độ trễ TB tích lũy',currentMetrics&&currentMetrics.count>0?(currentMetrics.sum/currentMetrics.count*1000).toFixed(1)+' ms':'Chưa có mẫu']);
      entries.push(['Độ trễ TB giữa 2 lần đo',delta&&delta.meanMs!==null?delta.meanMs.toFixed(1)+' ms':'Chưa có mẫu']);
      cards('health',entries);
      note('health', 'Số liệu Gateway gồm các request được Micrometer ghi nhận, không phải độ trễ riêng Identity hay P95. '+(delta?'Khoảng đo mới: '+delta.count+' request.':'Bấm Làm mới sau khi có thêm request để đo khoảng mới.')+' Nếu metric thiếu hoặc reset, không hiển thị số giả. Cache hit/miss riêng chưa hỗ trợ.');
    }
    if (current===epoch) notice('');
  } catch(e) {if (current===epoch && e.name!=='AbortError') notice(e.message);}
  finally {if(current===epoch){loadController=null; $('reload').disabled=false;}}
}
function choose(name) {
  active=name;
  for (const el of document.querySelectorAll('nav [data-page]')) {
    if(el.dataset.page===name) el.setAttribute('aria-current','page'); else el.removeAttribute('aria-current');
    $(el.dataset.page).hidden=el.dataset.page!==name;
  }
  $('heading').textContent=names[name]; $('description').textContent=descriptions[name]; void load();
}
$('login-form').addEventListener('submit',async e=>{
  e.preventDefault(); const form=e.currentTarget, submit=form.querySelector('button'); if(submit.disabled||loggingOut)return; submit.disabled=true;
  try {
    const values=new FormData(form);
    const res=await request('/api/auth/login',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({username:values.get('username'),password:values.get('password')})},false);
    const data=await res.json(); if(typeof data.token!=='string'||!data.token) throw new Error('Không nhận được JWT.');
    token=data.token;
    const me=await json('/api/auth/me');
    if(!Array.isArray(me.roles)||!me.roles.includes('PLATFORM_SUPER_ADMIN')) throw new Error('Chỉ Platform Super Admin được truy cập Console.');
    $('identity').textContent=me.username; $('avatar').textContent=me.username.slice(0,2).toUpperCase(); $('login').hidden=true; $('login-brand').hidden=true; $('workspace').hidden=false; $('logout').hidden=false; $('heading').closest('.section-head').after($('message')); choose('overview');
  } catch(err){clearSession();notice(err.message);} finally {form.elements.password.value='';submit.disabled=false;}
});
$('logout').addEventListener('click',async()=>{
  if(loggingOut||!token||!confirm('Cơ chế hiện tại sẽ thu hồi toàn bộ JWT của tài khoản, kể cả ở Admin Web. Tiếp tục?'))return;
  loggingOut=true; $('logout').disabled=true; loadController?.abort(); epoch++;
  try{await request('/api/auth/logout',{method:'POST'});clearSession();notice('Đã đăng xuất và thu hồi các phiên.');}
  catch(e){clearSession();notice('Đã xóa token khỏi Console; chưa xác nhận thu hồi tại server: '+e.message);}
  finally{loggingOut=false; $('logout').disabled=false;}
});
for (const el of document.querySelectorAll('nav [data-page]')) el.addEventListener('click',()=>choose(el.dataset.page));
$('reload').addEventListener('click',()=>void load());
$('filters').addEventListener('submit',e=>{e.preventDefault(); appliedFilters = new URLSearchParams(); for(const [key,val] of new FormData(e.currentTarget)) if(String(val).trim()) appliedFilters.set(key,String(val).trim()); page=0;void load();});
$('prev').addEventListener('click',()=>{if(page>0){page--;void load();}});
$('next').addEventListener('click',()=>{if(page+1<pages){page++;void load();}});
$('export').addEventListener('click',async()=>{
  if(!token||loggingOut||$('export').disabled)return;
  const current=epoch, button=$('export');button.disabled=true;
  try {
    const res=await request(root+'/audit.csv?'+params());
    const blob=await res.blob(); if(current!==epoch||!token)return;
    const url=URL.createObjectURL(blob), link=document.createElement('a');link.href=url;link.download='identity-audit.csv';link.click();setTimeout(()=>URL.revokeObjectURL(url),1000);
  } catch(e){if(current===epoch)notice(e.message);} finally {if(current===epoch&&!loggingOut)button.disabled=false;}
});
