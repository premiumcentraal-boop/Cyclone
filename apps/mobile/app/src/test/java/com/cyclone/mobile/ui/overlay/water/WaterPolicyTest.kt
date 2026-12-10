package com.cyclone.mobile.ui.overlay.water
import org.junit.Assert.*
import org.junit.Test
class WaterPolicyTest{
 @Test fun oldInstallsNullAndUnknownStayGraphite(){for(s in listOf(null,"","future","water","GRAPHITE"))assertEquals(WaterChoice.GRAPHITE,WaterChoice.from(s));assertEquals(WaterChoice.WATER,WaterChoice.from("WATER"))}
 @Test fun onlyExplicitlySelectedNormalOwnedDecorIsRefracted(){for(on in listOf(false,true))for(ok in listOf(false,true))for(src in listOf(false,true))
   for(full in listOf(false,true))for(reduced in listOf(false,true))for(high in listOf(false,true)){
    val r=WaterPolicy.choose(on,ok,src,full,reduced,high)
    assertEquals(on&&ok&&src&&full&&!reduced&&!high,r==WaterRoute.OWNED)
    if(!ok||!on)assertEquals(WaterRoute.ORIGINAL,r)
   }}
 @Test fun outsideAWindowNeverReceivesAChildOrTriggersARequest(){assertEquals(WaterRoute.SMOKED,WaterPolicy.choose(true,true,false,true,false,false))}
 @Test fun disabledMotionIsOpaqueEvenWithAValidSource(){assertEquals(WaterRoute.OPAQUE,WaterPolicy.choose(true,true,true,true,true,false))}
 @Test fun highContrastAndLiteFailToOpaque(){assertEquals(WaterRoute.OPAQUE,WaterPolicy.choose(true,true,true,true,false,true));assertEquals(WaterRoute.OPAQUE,WaterPolicy.choose(true,true,true,false,false,false))}
 @Test fun protectedDoesNotAcquireAnyNewAppearance(){assertEquals(WaterRoute.ORIGINAL,WaterPolicy.choose(true,false,true,true,false,false))}
 @Test fun colorAndTextureAreIndependent(){val k=WaterCut();assertEquals(k.copy(finish=false).depth,k.depth,.0001f);assertTrue(k.depth/k.band<.43f);assertTrue(k.power>2f)}
}
