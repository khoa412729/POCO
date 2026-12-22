"""Offline contract checks for the reviewed tab layouts in adaptive_navigation.py."""
import sys,unittest
from pathlib import Path
from unittest.mock import patch
sys.path.insert(0,str(Path(__file__).resolve().parents[1]))
import adaptive_navigation as nav,agent_gateway as gw

GALLERY,CALCULATOR="com.miui.gallery","com.miui.calculator"
GEOMETRY={"display_id":0,"window_bounds_verified":True,"window_bounds":[0,0,100,100],"display_size":[100,100]}
def gallery(*selected):
    return {"package":GALLERY,"nodes":[
        {"description":"Ảnh","clickable":True,"selected":"photos" in selected},
        {"description":"Bộ sưu tập","clickable":True,"selected":"collections" in selected}]}
def calculator(selected):
    labels=("0","1","2") if selected=="standard" else sorted(nav.CONVERTER_PAGES)
    return {"package":CALCULATOR,"nodes":[
        {"text":"Máy tính","clickable":True,"selected":selected=="standard"},
        {"text":"Chuyển đổi","clickable":True,"selected":selected=="conversion"},
        *({"text":x} for x in labels)]}
def converter(title="Độ dài",units=2):
    prefix=CALCULATOR+":id/"
    return {"package":CALCULATOR,"nodes":[{"text":title,"view_id":prefix+"action_bar_title"},
                                          *({"view_id":prefix+"lyt_unit","clickable":True} for _ in range(units))]}

class AdaptiveNavigationTests(unittest.TestCase):
    def test_tab_state_needs_one_selected_tab_and_its_content(self):
        self.assertEqual(nav.tab_state("gallery",gallery("photos")),"photos")
        self.assertIsNone(nav.tab_state("gallery",gallery("photos","collections")))
        self.assertIsNone(nav.tab_state("gallery",gallery("collections")))
        self.assertIsNone(nav.tab_state("gallery",{**gallery("photos"),"package":"other.app"}))
        for state in ("standard","conversion"):self.assertEqual(nav.tab_state("calculator",calculator(state)),state)

    def test_converter_page(self):
        self.assertTrue(nav.converter_page(converter()))
        for bad in ({**converter(),"package":"other"},{**converter(),"truncated":True},converter(units=1),converter("Tiền tệ")):
            self.assertFalse(nav.converter_page(bad))

    def test_navigation_goals(self):
        self.assertEqual(gw.NAV,{"gallery.photos","gallery.collections","calculator.standard","calculator.conversion",
                                 "settings.home","settings.about","settings.wifi","settings.bluetooth","files.downloads"})

    def drive(self,frame,goal):
        """Run a goal against a fake calculator whose Back and tabs behave like the app."""
        class Fake:
            pkg=CALCULATOR
            def __init__(self):self.frame=frame;self.actions=[]
            def observe(self,include_text=False):return dict(self.frame,window=1,geometry=GEOMETRY)
            def act(self,action,*args,**kw):self.actions.append(action);self.frame=calculator("conversion")
        app=Fake()
        def click(a,match):
            hit,=[n for n in a.frame["nodes"] if match(n)]
            a.actions.append(hit["text"]);a.frame=calculator("standard" if hit["text"]=="Máy tính" else "conversion")
        with patch.object(nav.rt,"open_app",lambda pkg,c:app),patch.object(nav.ex,"navigate_control",click),\
             patch.object(nav.time,"sleep",lambda _:None):
            self.assertEqual(gw.navigate(None,goal),{"goal":goal,"verified":True})
        return app.actions

    def test_goal_leaves_a_converter_page_before_changing_tab(self):
        self.assertEqual(self.drive(converter(),"calculator.standard"),["back","Máy tính"])
        self.assertEqual(self.drive(converter(),"calculator.conversion"),["back"])
        self.assertEqual(self.drive(calculator("standard"),"calculator.standard"),[])

    def test_unknown_screen_is_not_navigated(self):
        with self.assertRaisesRegex(RuntimeError,"Unknown screen"):self.drive(converter("Tiền tệ"),"calculator.standard")

if __name__=="__main__":unittest.main()
