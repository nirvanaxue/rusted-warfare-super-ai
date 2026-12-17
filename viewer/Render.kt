package io.github.rwx.watch

import com.corrodinggames.rts.game.GameLogic
import com.corrodinggames.rts.game.map.TileMap
import com.corrodinggames.rts.gameFramework.GameEngine
import com.corrodinggames.rts.gameFramework.InputController
import com.corrodinggames.rts.gameFramework.MusicManager
import com.corrodinggames.rts.gameFramework.NullMusicFactory
import com.corrodinggames.rts.gameFramework.audio.NullSound
import com.corrodinggames.rts.gameFramework.audio.SoundEngine
import com.corrodinggames.rts.gameFramework.utility.AssetInputStream
import io.github.rwx.*
import io.github.rwx.app.AppOptions
import io.github.rwx.di.coreModule
import io.github.rwx.di.desktopModule
import io.github.rwx.i18n.LocaleSettings
import io.github.rwx.render.canvas.GameFontMetrics
import io.github.rwx.render.frame.GameViewport
import io.github.rwx.skia.SkiaGameSession
import io.github.rwx.ui.input.desktopGameKeyCode
import org.koin.core.context.GlobalContext
import org.koin.dsl.module
import org.jetbrains.skia.Pixmap
import org.jetbrains.skia.Surface
import java.awt.image.BufferedImage
import java.awt.image.DataBufferInt
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout
import java.io.File
import javax.imageio.ImageIO

class Render {
    val session: SkiaGameSession
    val game: GameLogic
    private var target: Surface? = null
    // Borrow the native raster only for the duration of a read. Resizes invalidate it.
    private val pixels by lazy { Pixmap() }
    private var w=0
    private var h=0
    init {
        val options=AppOptions.parseArgs(arrayOf("--window","--no-steam","--render-backend=skia"),isDesktop=true)
        GameEngine.isMenuBackgroundDisabled=true
        GameEngine.isNonAndroidVersion=true
        GameEngine.isDesktopInitialized=true
        GameEngine.isJavaDesktopVersion=true
        GameEngine.isPCOrIOSVersion=true
        InputController.b=DesktopInputHandler()
        MusicManager.musicFactory=NullMusicFactory()
        SoundEngine.soundFactory=object : NullSound() {
            override fun a(name: String?, stream: AssetInputStream?, registerByName: Boolean) =
                try { super.a(name,stream,registerByName) } finally { stream?.close() }
        }
        val di=GlobalContext.startKoin { modules(coreModule,desktopModule,module{single{options}}) }.koin
        val storage=di.get<PlatformStorage>()
        storage.createDirectories()
        GameFontMetrics.install(DesktopFontMetrics(storage))
        LocaleSettings.initialize()
        session=di.get<SkiaGameSession>()
        game=session.preload(GameViewport(1120,660)) as GameLogic
        game.soundEngine.soundDisabled=true
        GameEngine.gameLoopThread=Thread.currentThread()
    }
    fun load(file:File){
        System.clearProperty("ct.continuedTick")
        session.submitPointer(0f,0f,false,1)
        game.clearInputState()
        game.networkEngine.singleplayerServer=false
        game.isPaused=false
        game.gameSpeed=1f
        check(game.replayEngine.a(file.name,file)) { "回放读取失败，请选用铁锈战争 1.15 的完整录像。" }
        game.isStopped=false
        game.isPaused=true
        game.gameSpeed=1f
        game.updateCameraSystem()
    }
    fun advance() {
        game.update(game.networkEngine.currentStepRate)
    }
    fun key(code:Int,loc:Int,down:Boolean){
        desktopGameKeyCode(code,loc)?.let { session.submitKey(it,down) }
    }
    fun liveStep(width:Int,height:Int){
        session.updateFrame(GameViewport(width,height),0f,false)
        game.shouldSkipNextDraw=true
        game.gameLoop(1f,17)
    }
    fun resetKeys(){
        game.clearInputState()
        game.activeGameView?.settings?.let { pointers ->
            pointers.processEvent(game.mouseX,game.mouseY,false,-1)
            pointers.updateState()
            pointers.updateState()
        }
    }
    @JvmOverloads fun render(image:BufferedImage,cx:Float,cy:Float,zoom:Float,delta:Float,live:Boolean=false) {
        if(w!=image.width || h!=image.height) {
            w=image.width; h=image.height
            pixels.reset()
            target?.close()
            target=Surface.makeRasterN32Premul(w,h)
            game.updateWindowResolution(w,h)
            session.graphicsEngine().a(w,h)
        }
        val surface=target!!
        if(!live){
            game.zoom=zoom
            game.targetZoom=zoom/game.densityZoomScale
            game.updateCameraSystem()
            game.centerViewpoint(cx,cy)
        }
        game.clampCameraPosition()
        TileMap.updateLayerBuffers()
        val canvas=surface.canvas
        canvas.clear(0xff10161b.toInt())
        session.graphicsEngine().render(canvas,w,h) {
            TileMap.layerBufferManager.renderPendingRedraws(5)
            if(live)game.drawThreadSafe(delta) else game.drawWorldOnlyThreadSafe(delta)
        }
        check(surface.peekPixels(pixels))
        val stride=pixels.rowBytes.toLong()
        check(pixels.addr!=0L && stride>=4L*w && pixels.computeByteSize()>=stride*(h-1)+4L*w)
        val data=MemorySegment.ofAddress(pixels.addr).reinterpret(pixels.computeByteSize().toLong())
        val dst=(image.raster.dataBuffer as DataBufferInt).data
        if(stride==w*4L) MemorySegment.copy(data,ValueLayout.JAVA_INT,0L,dst,0,w*h)
        else for(j in 0 until h) MemorySegment.copy(data,ValueLayout.JAVA_INT,j*stride,dst,j*w,w)
        java.lang.ref.Reference.reachabilityFence(surface)
    }
    companion object {
        @JvmStatic fun main(args:Array<String>) {
            try {
                val viewer=Render()
                for(fn in args){
                    val file=File(fn)
                    viewer.load(file)
                    val e=viewer.game
                    val img=BufferedImage(1100,640,BufferedImage.TYPE_INT_ARGB_PRE)
                    println("LOADOK "+e.currentMapPath+" "+e.tileMap.worldWidth+" "+e.tileMap.worldHeight+" "+e.maxUnitCap+" "+e.currentTick)
                    var old=System.nanoTime()
                    for(n in intArrayOf(0,600,3600,12000,16696)){
                        while(e.currentTick<n && e.replayEngine.isReplaying){viewer.advance()}
                        val t=System.nanoTime()
                        val dur=(t-old)/1e9
                        for(j in 1..10)viewer.render(img,e.tileMap.worldWidth*.5f,e.tileMap.worldHeight*.5f,0.38f,1f)
                        println("WATCH "+e.currentTick+" time="+dur+" draw="+(System.nanoTime()-t)/1e7+" checksum="+e.replayEngine.f())
                        ImageIO.write(img,"png",File("shot-"+n+".png"))
                        old=System.nanoTime()
                    }
                }
            }catch(t:Throwable){ t.printStackTrace(); kotlin.system.exitProcess(1) }
            kotlin.system.exitProcess(0)
        }
    }
}
