"""Run against the signed-in, isolated localhost canvas acceptance server."""
from uuid import uuid4

from playwright.sync_api import sync_playwright


ROOT = "http://127.0.0.1:18794"
API = ROOT + "/api/free-canvases"


def open_board(context, name):
    page = context.new_page()
    page.goto(ROOT + "/free-creation/", wait_until="networkidle", timeout=20000)
    page.get_by_text("画布", exact=True).first.click()
    page.get_by_label("进入" + name, exact=True).click()
    page.get_by_label("文本节点").wait_for()
    return page


def exercise(context):
    name = "跨标签离线 " + uuid4().hex
    request = context.request
    board = request.post(API, data={"name": name}).json()["data"]
    url = f"{API}/{board}"
    note = dict(id="note-1", type="note", position=dict(x=250, y=230), data=dict(text="起点"))
    try:
        assert request.put(url + "/document", data={"revision": 0, "data": {"notes": [note]}}).ok
        offline = open_board(context, name)
        offline.route("**/document", lambda route: route.abort())
        offline.get_by_label("文本节点").fill("离线未提交")
        offline.get_by_text("保存失败，已暂存", exact=True).wait_for()

        # A live draft belongs to the first tab, even though IndexedDB is shared.
        online = open_board(context, name)
        assert online.get_by_label("文本节点").input_value() == "起点"
        online.get_by_label("文本节点").fill("云端最新")
        online.get_by_text("已保存", exact=True).wait_for()
        offline.close()

        recovered = open_board(context, name)
        assert recovered.get_by_label("文本节点").input_value() == "离线未提交"
        recovered.get_by_text("版本冲突", exact=True).wait_for()
        with recovered.expect_response(lambda r: r.url == url + "/copy") as response:
            recovered.get_by_role("button", name="保留副本", exact=True).click()
        copy_id = response.value.json()["data"]
        recovered.get_by_label("进入" + name + " 副本", exact=True).click()
        assert recovered.get_by_label("文本节点").input_value() == "离线未提交"
        assert request.get(url).json()["data"]["data"]["notes"][0]["data"]["text"] == "云端最新"
        assert open_board(context, name).get_by_label("文本节点").input_value() == "云端最新"
        print("PASS: live draft isolated, abandoned draft recovered, cloud original preserved")
    finally:
        for item in request.get(API).json()["data"]:
            if item["id"] == board or (item["id"] == locals().get("copy_id") and item["name"] == name + " 副本"):
                assert request.post(f"{API}/{item['id']}/trash?deleted=true&revision={item['revision']}").ok


with sync_playwright() as pw:
    browser = pw.chromium.launch(channel="msedge")
    try:
        shared = browser.new_context(viewport=dict(width=1480, height=900))
        shared.set_default_timeout(8000)
        exercise(shared)
    finally:
        browser.close()
