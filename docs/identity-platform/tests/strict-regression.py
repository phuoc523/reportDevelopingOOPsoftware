"""Isolated CI acceptance. Never point this test at an existing database."""
import csv
import io
import json
import os
import secrets
import urllib.request
import urllib.error
from pathlib import Path

assert os.environ.get("GITHUB_ACTIONS") == "true"
assert os.environ.get("TV1_ISOLATED_REGRESSION") == "1"
BASE = "http://127.0.0.1:18080"
PASSWORD = os.environ["TV1_TEST_PASSWORD"]
ADMIN = "regression.admin"
passed = 0

def check(label, condition):
    global passed
    if not condition:
        raise AssertionError(label)
    passed += 1
    print("PASS:", label, flush=True)

def call(method, path, status, token=None, body=None, headers=None):
    h = dict(headers or {})
    if token:
        h["Authorization"] = "Bearer " + token
    data = None
    if body is not None:
        data = json.dumps(body).encode()
        h["Content-Type"] = "application/json"
    req = urllib.request.Request(BASE + path, data=data, headers=h, method=method)
    try:
        res = urllib.request.urlopen(req, timeout=20)
    except urllib.error.HTTPError as e:
        res = e
    with res:
        code = res.status
        raw = res.read()
        response_headers = res.headers
    check(method + " " + path + " -> " + str(status) + " (actual " + str(code) + ")", code == status)
    return raw, response_headers

def obj(*args, **kwargs):
    return json.loads(call(*args, **kwargs)[0])

def login(username, password=PASSWORD, status=200):
    raw, headers = call("POST", "/api/auth/login", status,
                        body={"username": username, "password": password})
    if status == 200:
        return json.loads(raw)["token"]
    return headers

def account(name, **extra):
    return dict(username=name, email=name+"@example.test", password=PASSWORD, fullName=name, **extra)

def main():
    check("gateway health UP", obj("GET", "/actuator/health", 200)["status"] == "UP")
    check("identity route", b"Identity Service is running" in call("GET", "/api/auth/health", 200)[0])
    for asset in ("index.html", "console.css", "console.js", "metrics.js"):
        call("GET", "/tv1-console/" + asset, 200)
    call("GET", "/api/auth/me", 401)
    call("GET", "/api/auth/me", 401, "invalid.jwt.token")
    call("POST", "/internal/auth/introspect", 404)
    for endpoint in ("overview", "policies", "audit.csv"):
        call("GET", "/api/platform/tv1-console/" + endpoint, 401)
    admin = login(ADMIN)
    me = obj("GET", "/api/auth/me", 200, admin)
    check("platform role", "PLATFORM_SUPER_ADMIN" in me["roles"])
    a = obj("POST", "/api/platform/tenants", 201, admin, {"code":"reg-a","name":"Regression A"})["id"]
    b = obj("POST", "/api/platform/tenants", 201, admin, {"code":"reg-b","name":"Regression B"})["id"]
    check("two distinct tenants", a != b)
    obj("GET", "/api/platform/tenants/"+str(a), 200, admin)
    obj("GET", "/api/platform/tenants/"+str(a), 200, admin)
    for name, tenant, role in (("reg.brand",a,"BRAND_ADMIN"),("reg.tech",b,"TECHNICIAN")):
        created = obj("POST", "/api/platform/users", 201, admin, account(name, tenantId=tenant, roles=[role]))
        if name == "reg.tech":
            techid = created["id"]
    brand = login("reg.brand")
    tech = login("reg.tech")
    check("brand tenant", obj("GET", "/api/auth/me", 200, brand)["tenantId"] == a)
    call("GET", "/api/brand/users/search?tenantId="+str(b), 403, brand)
    call("GET", "/api/brand/users/"+str(techid), 403, brand)
    call("PATCH", "/api/brand/users/"+str(techid)+"/status", 403, brand, {"active":False,"locked":True})
    call("GET", "/api/audit/search?tenantId="+str(b), 403, brand)
    for endpoint in ("overview", "policies", "audit.csv"):
        call("GET", "/api/platform/tv1-console/"+endpoint, 403, brand)
    customer = obj("POST", "/api/auth/register", 201, body=account("reg.customer"))["token"]
    check("customer role", "CUSTOMER" in obj("GET", "/api/auth/me", 200, customer)["roles"])
    call("GET", "/api/platform/users", 403, customer)
    for endpoint in ("overview", "policies", "audit.csv"):
        call("GET", "/api/platform/tv1-console/"+endpoint, 403, customer)
    call("PATCH", "/api/platform/users/"+str(techid)+"/status", 200, admin, {"active":True,"locked":True})
    call("GET", "/api/auth/me", 401, tech)
    login("reg.tech", status=401)
    call("PATCH", "/api/platform/users/"+str(techid)+"/status", 200, admin, {"active":True,"locked":False})
    tech = login("reg.tech")
    call("PATCH", "/api/platform/users/"+str(techid)+"/roles", 200, admin, {"roles":["OPERATIONS_MANAGER"]})
    call("GET", "/api/auth/me", 401, tech)
    tech = login("reg.tech")
    check("new role reflected", "OPERATIONS_MANAGER" in obj("GET", "/api/auth/me", 200, tech)["roles"])
    call("PATCH", "/api/platform/tenants/"+str(b)+"/status", 200, admin, {"status":"SUSPENDED"})
    call("GET", "/api/auth/me", 401, tech)
    check("suspended tenant absent from public list", b not in [t["id"] for t in obj("GET", "/api/auth/tenants", 200)])
    call("PATCH", "/api/platform/tenants/"+str(b)+"/status", 200, admin, {"status":"ACTIVE"})
    tech = login("reg.tech")
    second = login("reg.tech")
    call("POST", "/api/auth/logout", 204, second)
    call("GET", "/api/auth/me", 401, tech)
    call("GET", "/api/auth/me", 401, second)
    # A separate unassigned account tests role-approval lifecycle; no real device or payment.
    staff = obj("POST", "/api/auth/register-staff", 201, body=account("reg.staff", tenantId=a, requestedRole="TECHNICIAN"))
    check("staff registration pending", staff["status"] == "PENDING_APPROVAL")
    login("reg.staff", status=401)
    call("POST", "/api/platform/users/"+str(staff["userId"])+"/approve", 200, admin)
    check("staff role after approval", "TECHNICIAN" in obj("GET", "/api/auth/me", 200, login("reg.staff"))["roles"])
    overview = obj("GET", "/api/platform/tv1-console/overview", 200, admin)
    check("real account and tenant counts", overview["accounts"] >= 5 and overview["tenants"] == 2)
    check("real audit login counts", overview["loginSuccess24h"] >= 5 and overview["loginFailure24h"] >= 2)
    policies = obj("GET", "/api/platform/tv1-console/policies", 200, admin)
    check("runtime cache and token policy", policies["tenantCacheEnabled"] and policies["tenantCacheTtlSeconds"] == 60 and policies["jwtExpirationMs"] == 86400000)
    search = obj("GET", "/api/audit/search?action=LOGIN&size=3", 200, admin)
    check("bounded filtered audit search", len(search["items"]) == 3 and all(x["action"]=="LOGIN" for x in search["items"]))
    raw, h = call("GET", "/api/platform/tv1-console/audit.csv?action=LOGIN&size=3", 200, admin)
    rows = list(csv.DictReader(io.StringIO(raw.decode("utf-8-sig"))))
    check("CSV exact page and no sensitive columns", len(rows)==3 and all(r["action"]=="LOGIN" for r in rows) and set(rows[0])=={"id","occurredAt","actorId","tenantId","action","targetType","targetId","outcome"})
    check("CSV attachment and no-store", "attachment" in h.get("Content-Disposition","") and "no-store" in h.get("Cache-Control",""))
    call("GET", "/api/platform/tv1-console/audit.csv?size=101", 400, admin)
    call("GET", "/api/platform/users/search?size=0", 400, admin)
    # Browser check on same disposable database, no real account credentials.
    from playwright.sync_api import sync_playwright, expect
    with sync_playwright() as p:
        browser = p.chromium.launch()
        page = browser.new_page(viewport={"width":1366,"height":900}, accept_downloads=True)
        page.goto(BASE+"/tv1-console/index.html")
        page.locator('[name=username]').fill(ADMIN)
        page.locator('[name=password]').fill(PASSWORD)
        page.locator('#login-form button').click()
        expect(page.locator('#overview .metric')).to_have_count(4, timeout=20000)
        expect(page.locator('#identity')).to_have_text(ADMIN)
        check("browser login and real overview", True)
        page.screenshot(path=os.environ["TV1_SCREENSHOTS"]+"/overview.png")
        page.locator('[data-page=audit]').click()
        expect(page.locator('#rows tr').first).to_be_visible(timeout=20000)
        page.locator('#filters [name=outcome]').select_option("SUCCESS")
        page.locator('#filters button').click()
        expect(page.locator('#export')).to_be_enabled(timeout=20000)
        with page.expect_download(timeout=20000) as download:
            page.locator('#export').click()
        check("browser CSV download", download.value.suggested_filename == "identity-audit.csv")
        page.screenshot(path=os.environ["TV1_SCREENSHOTS"]+"/audit.png")
        page.locator('[data-page=policies]').click()
        expect(page.locator('#policies')).to_contain_text("24 giờ", timeout=20000)
        page.screenshot(path=os.environ["TV1_SCREENSHOTS"]+"/policies.png")
        page.locator('[data-page=health]').click()
        expect(page.locator('#health')).to_contain_text("Đang chạy", timeout=20000)
        page.screenshot(path=os.environ["TV1_SCREENSHOTS"]+"/health.png")
        page.set_viewport_size({"width":390,"height":844})
        check("mobile no horizontal document overflow", page.evaluate("document.documentElement.scrollWidth <= innerWidth"))
        page.screenshot(path=os.environ["TV1_SCREENSHOTS"]+"/mobile.png")
        browser.close()
    print("TOTAL VERIFIED ASSERTIONS:", passed, flush=True)

if __name__ == "__main__":
    main()
