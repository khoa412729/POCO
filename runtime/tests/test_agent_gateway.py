"""Offline contract checks for agent_gateway.py."""
import sys,unittest
from pathlib import Path
sys.path.insert(0,str(Path(__file__).resolve().parents[1]))
from agent_gateway import discover_controls,empty_search_exit,handoff,handoff_target,matching_marker,resolve,text_file_row,text_view_verified,validate

class AgentGatewayTests(unittest.TestCase):
    def test_search_uses_the_app_display_and_a_settled_row(self):
        """A bare Enter would reach the app the owner is using; a row that still slides in is rejected on click."""
        from types import SimpleNamespace
        from unittest.mock import patch
        import agent_gateway as gw
        pkg="com.alphainventor.filemanager";name="a.txt";sent=[]
        def results(node,top):
            return {"package":pkg,"window":1,"geometry":{},"nodes":[{"view_id":pkg+":id/title","text":"Search: Downloads"},{"view_id":pkg+":id/filename","text":name,"bounds":[1,top+2,9,top+10]},{"view_id":pkg+":id/item_container","id":node,"clickable":True,"bounds":[0,top,10,top+12]}]}
        frames=[results("sliding",40),results("sliding",20),results("row",0),results("row",0)]
        a=SimpleNamespace(display_id=143,observe=lambda _:frames.pop(0) if len(frames)>1 else frames[0])
        editor=SimpleNamespace(a=a,observe=lambda:{"view_id":pkg+":id/edit","focused":True,"text":name})
        with patch.object(gw.ex,"search_editor",lambda c,app:(editor,1)),patch("input_runtime.focused_edit"),\
             patch.object(gw.rt,"geometry_valid",lambda f:True),patch("surface_display.shell",lambda command,**kw:sent.append(command)):
            self.assertEqual(gw.search_download_row(lambda *_:{"package":pkg},name),(a,"row"))
        self.assertEqual(sent,["input -d 143 keyevent 66"])
    def test_downloads_leaves_the_text_viewer(self):
        """open_text_file leaves its viewer open; the next file has to start from there."""
        from types import SimpleNamespace
        from unittest.mock import patch
        import agent_gateway as gw
        pkg="com.alphainventor.filemanager"
        def page(title,*extra):
            return {"package":pkg,"window":1,"geometry":{},"nodes":[{"view_id":pkg+":id/title","text":title},*extra]}
        def viewer(focused):
            return {"package":pkg,"window":1,"geometry":{},"nodes":[{"class":"android.widget.TextView","text":"a.txt"},{"view_id":pkg+":id/menu_save","clickable":True},{"view_id":pkg+":id/edit_line","editable":True,"focused":focused,"text":"x"}]}
        def run(*pages):
            pages=list(pages);sent=[]
            a=SimpleNamespace(observe=lambda _:pages[0],act=lambda action,node=None:(sent.append(action),pages.pop(0)))
            with patch.object(gw.rt,"open_app",lambda *_,**k:a),patch.object(gw.rt,"geometry_valid",lambda f:True):
                return gw.downloads(None),sent
        self.assertEqual(run(viewer(False),page("Search: Downloads"),page("Downloads")),({"status":"PASS","actions":2},["back","back"]))
        self.assertEqual(run(viewer(False),page("Downloads")),({"status":"PASS","actions":1},["back"]))
        with self.assertRaisesRegex(RuntimeError,"Unknown File Manager page"):run(viewer(True),page("Downloads"))
    def test_contract(self):
        a={"id":"find","op":"find_file","args":{"name":"a.txt"}}
        b={"id":"hash","op":"verify_file","args":{"name":{"from":"find","field":"name"},"sha256":"a"*64}}
        assert validate([a,b])==[a,b]
        assert resolve(b,{"find":{"name":"a.txt"}})["name"]=="a.txt"
        invalid=[
          [],[b,a],[a,a],[{**a,"op":"send"}],[{**a,"args":{"name":"../secret"}}],
          [{**a,"args":{"name":"a.txt","confirmed":True}}],
          [{**b,"args":{**b["args"],"name":{"from":"find","field":"size"}}}],
          [{"id":"go","op":"navigate","args":{"goal":"messenger.send"}}],
          [{**a,"args":{"name":"/sdcard/Download/a.txt"}}],
          [a]*13,
        ]
        for p in invalid:
            if p==[{**b,"args":{**b["args"],"name":{"from":"find","field":"size"}}}]:pass
            try:validate(p);assert False
            except ValueError:pass
        assert discover_controls({"nodes":[{"clickable":True,"view_id":"test.app:id/a","text":"private","enabled":True}]})==[{"view_id":"test.app:id/a","clickable":True}]
        try:discover_controls({"nodes":[],"sensitive_fields_omitted":True});assert False
        except RuntimeError:pass
        for op,args in (
            ("read_image_file",{"name":"a.jpg","language":"../bad"}),
            ("read_text_file",{"name":"../a.txt"}),
            ("extract_visible_text",{"package":"test.app","view_id":"*"}),
        ):
            try:validate([{"id":"a","op":op,"args":args}]);assert False
            except ValueError:pass
        assert validate([{"id":"go","op":"navigate","args":{"goal":"files.downloads"}}])
        pkg="com.alphainventor.filemanager"
        f={"package":pkg,"nodes":[{"view_id":pkg+":id/title","text":"Downloads"},{"view_id":pkg+":id/filename","text":"a.txt","bounds":[1,2,9,10]},{"view_id":pkg+":id/item_container","id":"row","clickable":True,"bounds":[0,0,10,12]}]}
        assert text_file_row(f,"a.txt")=="row"
        for bad in ({**f,"truncated":True},{**f,"nodes":f["nodes"]+[f["nodes"][-1]]}):
            try:text_file_row(bad,"a.txt");assert False
            except RuntimeError:pass
        geo={"window_bounds_verified":True,"display_id":0,"display_size":[100,100],"window_bounds":[0,0,100,100],"root_bounds":[0,0,100,100]}
        title={"class":"android.widget.TextView","text":"a.txt","bounds":[10,1,70,10]}
        save={"view_id":pkg+":id/menu_save","clickable":True,"bounds":[80,0,100,12]}
        body={"view_id":pkg+":id/edit_line","class":"android.widget.EditText","editable":True,"enabled":True,"text":"marker","bounds":[0,15,100,50]}
        empty=dict(body,text="",bounds=[0,50,100,60])
        viewer={"package":pkg,"geometry":geo,"nodes":[title,save,body]}
        assert text_view_verified(viewer,"marker","a.txt")
        assert not text_view_verified(viewer,"marker plus","a.txt")
        assert text_view_verified(dict(viewer,nodes=[title,save,empty,body]),"marker\n","a.txt")
        assert not text_view_verified(dict(viewer,nodes=[title,save,body,empty]),"marker","a.txt")
        assert not text_view_verified(viewer,"marker","b.txt")
        assert not text_view_verified(dict(viewer,nodes=[title,save,dict(body,focused=True)]),"marker","a.txt")
        assert not text_view_verified(dict(viewer,nodes=[title,save,body,dict(empty,bounds=[0,51,100,61])]),"marker\n","a.txt")
        assert not text_view_verified(dict(viewer,nodes=[title,save,body,dict(empty,text="extra")]),"marker\n","a.txt")
        assert not text_view_verified(dict(viewer,truncated=True),"marker","a.txt")
        assert not text_view_verified(dict(viewer,sensitive_fields_omitted=True),"marker","a.txt")
        assert not text_view_verified(dict(viewer,nodes=[title,save,body,dict(body)]),"marker","a.txt")
        assert validate([{"id":"open","op":"open_text_file","args":{"name":"a.txt"}}])
        assert validate([{"id":"sample","op":"sample_ui","args":{"package":"test.app","mode":"semantic"}}])
        assert validate([{"id":"wait","op":"wait_control","args":{"package":"test.app","view_id":"test.app:id/target","state":"enabled"}}])
        for op,args in (("sample_ui",{"package":"test.app","mode":"continuous"}),("wait_control",{"package":"test.app","view_id":"test.app:id/target","state":"anything"})):
            try:validate([{"id":"bad","op":op,"args":args}]);assert False
            except ValueError:pass
        assert validate([{"id":"status","op":"runtime_status","args":{}}])
        assert validate([{"id":"auto","op":"sample_ui","args":{"package":"test.app","mode":"auto"}}])
        assert validate([{"id":"label","op":"locate_label","args":{"package":"test.app","label":"Bluetooth","mode":"auto","language":"eng"}}])
        assert validate([{"id":"tab","op":"switch_tab","args":{"package":"test.app","source":"Photos","target":"Albums"}}])
        import realtime_runtime as real
        assert real.select_observation({"nodes":[{"class":"android.view.SurfaceView","view_id":"x"}]})=="visual"
        assert real.select_observation({"nodes":[{"clickable":True}]})=="semantic"
        assert real.normalize_label("  MÁY   TÍNH ")=="máy tính"
        fake={"nodes":[{"id":"s","text":"A","class":"android.widget.TextView","view_id":"tab","selected":True,"bounds":[0,0,10,10]},{"id":"t","text":"B","class":"android.widget.TextView","view_id":"tab","bounds":[10,0,20,10]},{"id":"p","clickable":True,"enabled":True,"bounds":[10,0,20,12]}]}
        assert real.tab_target(fake,"A","B")=="p"
        try:real.tab_target({"nodes":fake["nodes"]+[dict(fake["nodes"][2],id="duplicate")]},"A","B");assert False
        except RuntimeError:pass
        editor={"editable":True,"view_id":pkg+":id/edit","hint":"Search","text":"","id":"e"}
        exit_node={"class":"android.widget.ImageButton","description":"Thu gọn","clickable":True,"id":"exit"}
        sf={"package":pkg,"nodes":[editor,exit_node]}
        assert empty_search_exit(sf,pkg)=="exit"
        assert empty_search_exit({**sf,"nodes":[{**editor,"text":"private draft"},exit_node]},pkg) is None
        assert empty_search_exit({**sf,"nodes":[editor,exit_node,dict(exit_node,id="other")]},pkg) is None
        assert empty_search_exit({**sf,"sensitive_fields_omitted":True},pkg) is None
        assert empty_search_exit({**sf,"package":"other.app"},pkg) is None
        source,vid,label,dst,mid,marker=("com.android.settings","com.android.settings:id/title","Bộ nhớ","com.miui.securitycenter","com.miui.securitycenter:id/action_bar_title_expand","Dung lượng lưu trữ")
        hf={"package":source,"geometry":{"window_bounds_verified":True,"display_id":0,"window_bounds":[0,0,100,200],"display_size":[100,200]},"nodes":[{"id":"label","view_id":vid,"text":label,"bounds":[10,10,40,20]},{"id":"row","clickable":True,"bounds":[0,0,80,50]}]}
        assert handoff_target(hf,source,vid,label)=="row"
        assert matching_marker({**hf,"package":dst,"nodes":[{"view_id":mid,"text":marker}]},dst,mid,marker)
        for bad in ({**hf,"truncated":True},{**hf,"sensitive_fields_omitted":True},{**hf,"nodes":hf["nodes"]+[dict(hf["nodes"][0],id="duplicate")]},{**hf,"nodes":[hf["nodes"][0],dict(hf["nodes"][1],checkable=True)]}):
            try:handoff_target(bad,source,vid,label);assert False
            except RuntimeError:pass
        assert handoff_target({**hf,"nodes":hf["nodes"]+[{"editable":True,"focused":True,"text":"draft"}]},source,vid,label)=="row"
        try:handoff(lambda *a:{"package":"other.app"},source,vid,label,dst,mid,"Unknown marker");assert False
        except RuntimeError:pass
        assert validate([{"id":"hop","op":"handoff","args":{"package":source,"view_id":vid,"label":label,"destination":dst,"marker_id":mid,"marker":marker}},{"id":"read","op":"read_foreground_text","args":{"package":{"from":"hop","field":"package"},"view_id":dst+":id/storage_size"}}])
        step={"id":"edit","op":"edit_focused_text","args":{"package":"test.app","view_id":"test.app:id/editor","expected":"abc","text":"Việt","span":"1:2"}}
        assert validate([step])
        assert validate([{**step,"args":{**step["args"],"text":"x"*2001}}])
        for key,val in (("text","\x00"),("span","bad"),("view_id","*")):
            try:validate([{**step,"args":{**step["args"],key:val}}]);assert False
            except ValueError:pass
        assert validate([{"id":"scoped","op":"locate_label_in_control","args":{"package":"test.app","label":"brand name","view_id":"test.app:id/word","language":"eng"}}])
        assert validate([{"id":"stream","op":"stream_status","args":{}},{"id":"watch","op":"observe_active_stream","args":{}}])
        assert validate([{"id":"tab","op":"visual_switch_tab","args":{"package":"com.miui.calculator","source":"Máy tính","target":"Chuyển đổi"}}])
        assert validate([{"id":"perceive","op":"perceive","args":{"package":"test.app","mode":"auto"}}])

if __name__=="__main__":unittest.main()
