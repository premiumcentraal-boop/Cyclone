package com.cyclone.mobile.ui.overlay
import com.cyclone.mobile.ui.overlay.water.*
import com.cyclone.mobile.runtime.background.*
import org.junit.Assert.*
import org.junit.Test
class GlassReleaseTest {
 @Test fun previousIsDefaultAndBothPersistAcrossRecreation(){
    var disk:String?=null;val a=MaterialMemory();a.load{disk};assertEquals(WaterChoice.GRAPHITE,a.choice.value)
    a.set(WaterChoice.WATER){disk=it};assertEquals("WATER",disk);val b=MaterialMemory();b.load{disk};assertEquals(WaterChoice.WATER,b.choice.value)
    b.set(WaterChoice.GRAPHITE){disk=it};val c=MaterialMemory();c.load{disk};assertEquals(WaterChoice.GRAPHITE,c.choice.value)
    assertEquals(listOf("Classic","Glass (Premium)"),WaterChoice.entries.map{it.label});assertEquals(WaterChoice.GRAPHITE,WaterChoice.from("future"))
 }
 @Test fun idleDictationIsUnambiguousEmptyHostOnly(){
    val t=WorkspaceTaskUi("x",app="Cyclone",packageName="com.cyclone.mobile",goal="test")
    fun ok(w:WorkspaceTaskUi?=null,m:Boolean=false,fg:OverlayChromeState=OverlayChromeState.IDLE,b:Boolean=false,o:Boolean=false,i:Boolean=false,a:Boolean=false,s:String="",v:Boolean=false)=glassIdleEligible(w,m,fg,b,o,i,a,s,v)
    assertTrue(ok());for(phase in TaskPhase.entries)assertFalse(ok(w=t.copy(phase=phase)))
    for(phase in OverlayChromeState.entries.filter{it!=OverlayChromeState.IDLE})assertFalse(ok(fg=phase))
    assertFalse(ok(m=true));assertFalse(ok(b=true));assertFalse(ok(o=true));assertFalse(ok(i=true));assertFalse(ok(a=true));assertFalse(ok(s="a draft"));assertFalse(ok(v=true))
 }
 @Test fun largeSmallAndExternalObeySameFallback(){for(source in listOf(false,true))for(reduced in listOf(false,true))for(high in listOf(false,true)){
    val r=WaterPolicy.choose(true,true,source,true,reduced,high);assertEquals(if(high||reduced)WaterRoute.OPAQUE else if(source)WaterRoute.OWNED else WaterRoute.SMOKED,r)
 }}
}
