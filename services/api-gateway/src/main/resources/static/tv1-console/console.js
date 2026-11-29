'use strict';
const $ = id => document.getElementById(id);
const root = '/api/platform/tv1-console';
let token = null, active = 'overview', page = 0, pages = 0, epoch = 0;
const names = {overview:'Tổng quan bảo mật',audit:'Nhật ký & CSV',policies:'Chính sách hiện hành',health:'Giám sát nền tảng'};
function notice(text) { $('message').textContent = text; }
function clearSession() {
  epoch++; token = null; $('workspace').hidden = true; $('login').hidden = false;
  $('logout').hidden = true; $('identity').textContent = '';
  for (const id of ['overview','policies','health','rows']) $(id).replaceChildren();
  $('audit-count').textContent = ''; $('page-label').textContent = '';
  $('filters').reset(); page = 0; pages = 0; active = 'overview';
}
async function request(path, options = {}, auth = true) {
  const headers = new Headers(options.headers || {});
  if (auth && token) headers.set('Authorization', 'Bearer ' + token);
  const res = await fetch(path, {...options, headers, cache:'no-store', credentials:'omit', redirect:'error'});
  if (!res.ok) {
    if (auth && res.status === 401) clearSession();
    throw new Error('HTTP ' + res.status + (res.status === 429 ? ' — quá giới hạn truy cập; thử lại sau.' : ''));
  }
  return res;
}
async function json(path) { return (await request(path)).json(); }
function metric(container, label, value) {
  const card = document.createElement('div'); card.className = 'metric';
  const title = document.createElement('span'); title.textContent = label;
  const val = document.createElement('strong'); val.textContent = value ?? 'Chưa có dữ liệu';
  card.append(title,val); container.append(card);
}
function cards(id, entries) {
  const box = document.createElement('div'); box.className = 'metrics';
  for (const [label,value] of entries) metric(box,label,value);
  $(id).replaceChildren(box);
}
function params() {
  const result = new URLSearchParams();
  for (const [key,val] of new FormData($('filters'))) if (String(val).trim()) result.set(key,String(val).trim());
  result.set('page',String(page)); result.set('size','25'); return result;
}
async function load() {
  if (!token) return;
  const current = ++epoch, selected = active;
  notice('Đang tải dữ liệu…');
  try {
    if (selected === 'overview') {
      const d = await json(root+'/overview'); if (current !== epoch) return;
      cards('overview',[['Tài khoản',d.accounts],['Thương hiệu',d.tenants],['Đăng nhập thành công / 24h',d.loginSuccess24h],['Đăng nhập thất bại / 24h',d.loginFailure24h],['Cập nhật',new Date(d.measuredAt).toLocaleString('vi-VN')]]);
    } else if (selected === 'policies') {
      const d = await json(root+'/policies'); if (current !== epoch) return;
      cards('policies',[['Tenant Cache',d.tenantCacheEnabled?'Bật':'Tắt'],['Cache TTL',d.tenantCacheTtlSeconds+' giây'],['JWT hết hạn sau',d.jwtExpirationMs/60000+' phút'],['Đăng xuất','Thu hồi toàn bộ phiên'],['Giới hạn lượt thử đăng nhập','8 lượt / 5 phút'],['Refresh token',d.refreshTokenSupported?'Có':'Chưa hỗ trợ'],['Thu hồi từng phiên',d.individualSessionsSupported?'Có':'Chưa hỗ trợ']]);
    } else if (selected === 'audit') {
      const d = await json('/api/audit/search?'+params()); if (current !== epoch) return;
      pages = d.totalPages; $('audit-count').textContent = d.totalElements+' bản ghi phù hợp';
      $('rows').replaceChildren();
      for (const item of d.items) {
        const tr = document.createElement('tr');
        for (const v of [new Date(item.occurredAt).toLocaleString('vi-VN'),item.tenantId,item.actorId,item.action,[item.targetType,item.targetId].filter(Boolean).join(' / '),item.outcome]) {
          const td = document.createElement('td'); td.textContent = v ?? '—'; tr.append(td);
        }
        $('rows').append(tr);
      }
      $('page-label').textContent = pages ? (page+1)+' / '+pages : 'Không có trang';
      $('prev').disabled = page===0; $('next').disabled = page+1>=pages; $('export').disabled = d.items.length===0;
    } else {
      const checks = await Promise.allSettled([
        request('/actuator/health',{},false).then(r=>r.json()),
        request('/api/auth/health',{},false).then(r=>r.text()),
        request('/actuator/prometheus',{},false).then(r=>r.text())
      ]);
      if (current !== epoch) return;
      const [gateway,identity,metrics] = checks;
      const entries = [['Gateway',gateway.status==='fulfilled'?gateway.value.status:'Không khả dụng'],['Identity',identity.status==='fulfilled'?identity.value:'Không khả dụng']];
      if (metrics.status==='fulfilled') {
        let count=0,sum=0,foundCount=false,foundSum=false;
        for (const line of metrics.value.split('\n')) {
          const match = line.match(/^spring_cloud_gateway_requests_seconds_(count|sum)(?:\{[^}]*\})?\s+([0-9.eE+-]+)(?:\s|$)/);
          if (!match) continue;
          const number=Number(match[2]); if (!Number.isFinite(number)) continue;
          if (match[1]==='count') {count+=number;foundCount=true;} else {sum+=number;foundSum=true;}
        }
        entries.push(['Request Gateway (từ lúc khởi động)',foundCount?count:'Chưa có metric'],['Độ trễ trung bình',foundCount&&foundSum&&count>0?(sum/count*1000).toFixed(1)+' ms':'Chưa có metric']);
      } else entries.push(['Prometheus Gateway','Không khả dụng']);
      entries.push(['Cache hit/miss riêng','Chưa hỗ trợ']);
      cards('health',entries);
    }
    if (current===epoch) notice('');
  } catch(e) {if (current===epoch || !token) notice(e.message);}
}
function choose(name) {
  active=name;
  for (const el of document.querySelectorAll('nav [data-page]')) {
    if(el.dataset.page===name) el.setAttribute('aria-current','page'); else el.removeAttribute('aria-current');
    $(el.dataset.page).hidden=el.dataset.page!==name;
  }
  $('heading').textContent=names[name]; void load();
}
$('login-form').addEventListener('submit',async e=>{
  e.preventDefault(); const form=e.currentTarget, submit=form.querySelector('button'); submit.disabled=true;
  try {
    const values=new FormData(form);
    const res=await request('/api/auth/login',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({username:values.get('username'),password:values.get('password')})},false);
    const data=await res.json(); if(typeof data.token!=='string'||!data.token) throw new Error('Không nhận được JWT.');
    token=data.token;
    const me=await json('/api/auth/me');
    if(!Array.isArray(me.roles)||!me.roles.includes('PLATFORM_SUPER_ADMIN')) throw new Error('Chỉ Platform Super Admin được truy cập Console.');
    $('identity').textContent=me.username; $('login').hidden=true; $('workspace').hidden=false; $('logout').hidden=false; choose('overview');
  } catch(err){clearSession();notice(err.message);} finally {form.elements.password.value='';submit.disabled=false;}
});
$('logout').addEventListener('click',async()=>{
  if(!confirm('Cơ chế hiện tại sẽ thu hồi toàn bộ JWT của tài khoản, kể cả ở Admin Web. Tiếp tục?'))return;
  try{await request('/api/auth/logout',{method:'POST'});clearSession();notice('Đã đăng xuất và thu hồi các phiên.');}
  catch(e){clearSession();notice('Đã xóa token khỏi Console; chưa xác nhận thu hồi tại server: '+e.message);}
});
for (const el of document.querySelectorAll('nav [data-page]')) el.addEventListener('click',()=>choose(el.dataset.page));
$('reload').addEventListener('click',()=>void load());
$('filters').addEventListener('submit',e=>{e.preventDefault();page=0;void load();});
$('prev').addEventListener('click',()=>{if(page>0){page--;void load();}});
$('next').addEventListener('click',()=>{if(page+1<pages){page++;void load();}});
$('export').addEventListener('click',async()=>{
  if(!token)return;
  const current=epoch, button=$('export');button.disabled=true;
  try {
    const res=await request(root+'/audit.csv?'+params());
    const blob=await res.blob(); if(current!==epoch||!token)return;
    const url=URL.createObjectURL(blob), link=document.createElement('a');link.href=url;link.download='identity-audit.csv';link.click();setTimeout(()=>URL.revokeObjectURL(url),1000);
  } catch(e){notice(e.message);} finally {if(current===epoch)button.disabled=false;}
});
