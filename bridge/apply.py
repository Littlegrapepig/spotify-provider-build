from pathlib import Path
import json,subprocess,shutil
base="2ab5d8f9cdce8c27e2654c9763f8eebf2e98adcf"
src=Path('media-plugin/src/main/java/dev/kifranei/ampp/media/')
def git(*args):return subprocess.check_output(['git',*args],text=True)
for p in git('diff','--name-only',base,'HEAD','--','media-plugin/src').splitlines():
    if Path(p).name in ('MediaIntegrationsPlugin.kt','MiuixSettingsPage.kt'):
        git('restore','--source='+base,'--',p)
manifest=Path('media-plugin/plugin.json')
j=json.loads(manifest.read_text())
j.update(versionCode=32,versionName="1.5.0-bridge.1",name="AM 媒体增强 · Bridge 测试版",author="Kifranei & contributors / Bridge fork",description="Apple Music 7.1.0 (1635) · AM++ 独立播放器试验适配。词幕、封面取色、设备、玻璃、睡眠定时与进度恢复。")
manifest.write_text(json.dumps(j,ensure_ascii=False,indent=2))
p=src/'MediaIntegrationsPlugin.kt'
s=p.read_text()
latest=git('show','HEAD:'+str(p))
s=s.replace('1.4.2/24','1.5.0-bridge.1/32')
s=s.replace('    override fun onLoad',latest[latest.index('    private var standaloneHost'):latest.index('    override fun onLoad')]+'    override fun onLoad')
s=s.replace('configured = store.read()',"""standaloneHost = detectStandaloneHost(context.hostClassLoader)
        configured = store.read()
        val marker = java.io.File(context.dataDirectory,"bridge.init")
        if (!marker.exists()) {
            configured = configured.copy(lyricon=true, playerGlass=true, iosControls=true, monetMode=MonetMode.COVER, autoTransition=false)
            runCatching { store.write(configured); marker.createNewFile() }.onFailure { context.log("Bridge defaults",it) }
        }""")
s=s.replace('val app = runtime.application','''val app = runtime.application
        runCatching { status += Bridge.start(runtime,configured)\n            if(standaloneHost && configured.monetMode == MonetMode.COVER) status += "封面取色由 Bridge 接管，原生全局取色关闭" }.onFailure { runtime.log("Bridge start",it) }''')
s=s.replace('install(text.monetCoverColor, configured.monetMode.isEnabled', 'install(text.monetCoverColor, (!standaloneHost || configured.monetMode == MonetMode.SYSTEM) && configured.monetMode.isEnabled')
for key in ['"Player artwork recovery"','"Player background recovery"','"Player TTML download"','text.iosControls','text.volumeBar','text.playerAppearance','text.autoTransition']:
    s=s.replace('install('+key+', ','install('+key+', !standaloneHost && ')
s=s.replace('.associateWith(PluginProfiles::supports)', '.associateWith { PluginProfiles.supports(it) && (!standaloneHost || it !in listOf("volumeBar","playerAppearance","autoTransition")) }')
p.write_text(s)
p=src/'PlayerDialogsIntegration.kt'
s=p.read_text().replace('if (view.id == sleepTitleId) {','if (sleepTitleId != 0 && view.id == sleepTitleId) {\n                        Bridge.bind(view,dialog)')
p.write_text(s)
shutil.copy('../bridge/Bridge.kt',src/'Bridge.kt')
test=Path(str(src).replace('/main/','/test/'))
test.mkdir(parents=True,exist_ok=True)
(test/'BridgeResumeTest.kt').write_text("""package dev.kifranei.ampp.media
import org.junit.Test
import org.junit.Assert.*
class BridgeResumeTest {
    @Test fun behind(){assertTrue(ResumeRule.eligible("a","a",50,90000,90000,44000,40000,false))}
    @Test fun other(){assertFalse(ResumeRule.eligible("a","b",50,90000,90000,44000,0,false))}
    @Test fun manual(){assertFalse(ResumeRule.eligible("a","a",50,90000,90000,44000,0,true))}
    @Test fun ahead(){assertFalse(ResumeRule.eligible("a","a",50,90000,90000,44000,45000,false))}
    @Test fun expired(){assertFalse(ResumeRule.eligible("a","a",86400001,90000,90000,44000,0,false))}
    @Test fun end(){assertFalse(ResumeRule.eligible("a","a",50,90000,90000,89999,0,false))}
    @Test fun version(){assertFalse(ResumeRule.eligible("a","a",50,90000,96000,44000,0,false))}
}
""")
