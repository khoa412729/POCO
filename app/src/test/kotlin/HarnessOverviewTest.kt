import com.google.gson.JsonParser
import com.mobilemcp.pro.home.*
import com.mobilemcp.pro.service.*
import org.junit.Assert.*
import org.junit.Test

class HarnessOverviewTest {
    @Test fun nativeLoginFileDoesNotProveAuthOrInference() {
        val info = JsonParser.parseString("""{"packaged":true,"prepared":true,"login_file_present":true}""").asJsonObject
        assertTrue(HarnessOverview.native(info).contains("chưa kiểm tra"))
        assertFalse(HarnessOverview.native(info).contains("Sẵn sàng"))
        assertTrue(HarnessOverview.native(info, NativeAuth(true, 1)).contains("Đã xác thực CLI"))
    }
    @Test fun wifiLossIsNotDebianOrNativeFailure() {
        val state = HomeState(Readiness(Signals(service="RUNNING",remotePhase="connected",accessibilityEnabled=true,accessibilityBound=true,adb=false,wifi=false,shell=true,debianConfigured=true,debian="ready")))
        assertEquals("Không có Wi-Fi", HarnessOverview.part(state.part(Way.ADB)))
        assertEquals("Sẵn sàng", HarnessOverview.part(state.part(Way.DEBIAN)))
        assertEquals("Sẵn sàng", HarnessOverview.part(state.part("app_shell")))
    }
    @Test fun authReadbackIsMinimal() {
        assertEquals(true, nativeAuthResult("claude", """{"loggedIn":true,"email":"secret"}""", 0))
        assertEquals(false, nativeAuthResult("claude", """{"loggedIn":false}""", 1))
        assertNull(nativeAuthResult("claude", "limit reached", 1))
        assertEquals(true, nativeAuthResult("codex", "Logged in using ChatGPT", 0))
        assertNull(nativeAuthResult("codex", "network error", 1))
    }
}
