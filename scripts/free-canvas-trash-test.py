from uuid import uuid4

from playwright.sync_api import sync_playwright


ROOT = "http://127.0.0.1:18794"
API = ROOT + "/api/free-canvases"

with sync_playwright() as pw:
    browser = pw.chromium.launch(channel="msedge")
    page = browser.new_page(viewport=dict(width=1480, height=900))
    page.set_default_timeout(7000)
    name = "回收站验收 " + uuid4().hex[:6]
    board = page.request.post(API, data={"name": name}).json()["data"]
    try:
        page.goto(ROOT + "/free-creation/", wait_until="networkidle", timeout=20000)
        page.get_by_text("画布", exact=True).first.click()
        page.get_by_label("进入" + name, exact=True).wait_for()
        page.get_by_role("button", name=name + "更多操作").click()
        page.get_by_text("移入回收站", exact=True).click()
        page.get_by_label("进入" + name, exact=True).wait_for(state="detached")
        page.get_by_role("button", name="回收站", exact=True).click()
        page.get_by_label("恢复" + name, exact=True).click()
        page.get_by_role("button", name="返回画布", exact=True).click()
        page.get_by_label("进入" + name, exact=True).wait_for()
        assert page.request.get(API).json()["data"][0]["name"] == name
        print("PASS: soft delete and restore")
    finally:
        row = next((item for item in page.request.get(API).json()["data"] if item["id"] == board), None)
        if row:
            page.request.post(f"{API}/{board}/trash?deleted=true&revision={row['revision']}")
        browser.close()
