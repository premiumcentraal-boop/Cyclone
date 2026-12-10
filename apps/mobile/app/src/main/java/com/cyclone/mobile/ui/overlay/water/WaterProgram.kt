package com.cyclone.mobile.ui.overlay.water

internal const val WATER_CELL="""
// Ledger: lift the source shoulders and use intermediate diffusion under an invariant white progress layer.
// The single child is Cyclone decoration after a bounded native blur; text, controls and third-party windows are absent.
uniform shader content;uniform float2 extent;uniform float2 light;uniform float dp;
uniform float corner;uniform float band;uniform float depth;uniform float finish;uniform float exponent;uniform float readEnd;uniform float paused;uniform float rtl;uniform float dockPop;uniform float probeLayer;uniform float edgeProbe;uniform float meterValid;
uniform float4 m0;uniform float4 m1;uniform float4 m2;uniform float4 m3;uniform float4 m4;uniform float4 m5;uniform float4 m6;uniform float4 m7;
float ownInk(float2 p,float4 b,float pad,float fall){
 float2 u=max(max(b.xy-p,p-b.zw),float2(0.));return 1.-smoothstep(pad,pad+fall,length(u));
}
float3 inGamut(float y,float3 drift,float amount){
 float hi=max(max(drift.r,drift.g),drift.b),lo=-min(min(drift.r,drift.g),drift.b);
 float limit=min((1.-y)/max(hi,.00001),y/max(lo,.00001));return float3(y)+drift*min(amount,max(0.,limit));
}
float lum(float3 c){return dot(c,float3(.2126,.7152,.0722));}
float3 linearize(float3 c){return mix(c/12.92,pow((c+.055)/1.055,float3(2.4)),step(float3(.04045),c));}
float3 encode(float3 c){return mix(12.92*c,1.055*pow(clamp(c,0.,1.),float3(1./2.4))-.055,step(float3(.0031308),c));}
float3 ray(float2 uv,float3 base){half4 r=content.eval(uv);return float3(r.rgb)+base*(1.-float(r.a));}
half4 main(float2 p){
 float2 h=extent/(2.*dp),z=p/dp-h;float r=min(corner,min(h.x,h.y)*.92);
 float2 q=abs(z)-(h-r),e=max(q,float2(0.));
 float g=pow(pow(e.x,exponent)+pow(e.y,exponent),1./exponent);
 float d=r-g-min(max(q.x,q.y),0.);if(d<0.)return content.eval(p);
 float2 n=g>.0001?normalize(pow(e/max(g,.001),float2(exponent-1.))+float2(.0000001))*sign(z):
               (q.x>q.y?float2(sign(z.x),0.):float2(0.,sign(z.y)));
 float w=min(band,min(h.x,h.y)*.78), t=clamp(d/max(w,.01),0.,1.);
 float profile=smoothstep(0.,.29,t)*(1.-smoothstep(.21,1.,t));
 float2 unit=z/max(h,float2(.001)),dir=normalize(light+float2(.00001));
 float shoulder=smoothstep(-.45,1.05,dot(unit,dir));
 float link=smoothstep(0.,3.2,d);
 float2 sag=link*float2(3.2*unit.x+2.6*unit.y,1.45*unit.y-1.35*unit.x)*(.55+.45*shoulder);
 float2 uv=p-dp*(n*min(depth,.42*w)*profile+sag);
 half4 a=content.eval(uv);if(finish<.5||a.a<.01)return a;
 float3 col=float3(a.rgb)/max(float(a.a),.00001);
 // The quiet lower reading volume rolls up from the base. It is not a glyph-aligned rectangle.
 float py=p.y/dp,xx=rtl>.5?1.-p.x/extent.x:p.x/extent.x;
 float paper=1.-smoothstep(readEnd+2.,readEnd+67.,xx*extent.x/dp+(py-h.y)*.035);
 float reading=smoothstep(14.,55.,py+4.*(1.-xx))*paper;
 float px=xx*extent.x/dp;float widthDp=extent.x/dp;
 // A single curved neutral-density volume spans the header and softly tapers toward the
 // lower right. No separate dark control puddle or vertical gray slab on white content.
 float body=smoothstep(27.,min(108.,h.y*1.55),py);
 float reach=mix(widthDp+12.,readEnd+12.,body);
 float shoulderField=1.-smoothstep(reach-5.,reach+max(54.,widthDp*.30),px+3.0*unit.y*unit.y);
 float field=smoothstep(.35,edgeProbe>0.5&&edgeProbe<1.5?1.05:10.5,d)*shoulderField;
 float aperture=dp*link*(2.0+3.45*reading+1.5*profile+.70*shoulder);
 float2 axis=normalize(float2(1.,.34*unit.x+.30*unit.y-.22));float2 x=axis*aperture,y=float2(-axis.y,axis.x)*aperture*.80;
 float3 gathered=col*.160;
 gathered+=(ray(uv+.62*x+.23*y,col)+ray(uv-.62*x-.23*y,col))*.140;
 gathered+=(ray(uv+.26*x+.77*y,col)+ray(uv-.26*x-.77*y,col))*.125;
 gathered+=(ray(uv+1.10*x-.52*y,col)+ray(uv-1.10*x+.52*y,col))*.088;
 gathered+=(ray(uv-.29*x+1.20*y,col)+ray(uv+.29*x-1.20*y,col))*.067;
 if(edgeProbe<1.5)col=mix(col,gathered,.49+.23*reading);
 if(probeLayer>.5&&probeLayer<1.5)return half4(half3(clamp(col,0.,1.))*a.a,a.a);
 if(dockPop>1.5){
   // Lift the diffused owned pixels in linear light. Preserve neutral highlights and hue headroom.
   float3 src=linearize(clamp(col,0.,1.));float Y=lum(src);
   float lift=.31*(1.-Y)*(1.-exp(-3.2*Y))*(1.-smoothstep(.72,.985,Y))*smoothstep(.001,.025,Y);
   float y=clamp(Y+lift,0.,1.);
   float3 drift=(src-float3(Y))*(y/max(Y,.0001));
   float ch=max(max(src.r,src.g),src.b)-min(min(src.r,src.g),src.b);
   float3 rich=inGamut(y,drift,1.+.34*smoothstep(.003,.040,ch)*(1.-smoothstep(.78,.985,Y)));
   if(probeLayer>1.5)return half4(half3(encode(rich))*a.a,a.a);
   // One softly joined volume near our own type, never a full-panel plate or a stroke around text.
   float2 pos=p/dp;
   float mask=max(ownInk(pos,m0+float4(-25.,-1.,4.,1.),2.,24.),
      max(ownInk(pos,m1+float4(-19.,-1.,17.,1.),2.,21.),ownInk(pos,m2+float4(-20.,-1.,3.,1.),2.,21.)));
   mask=max(mask,max(ownInk(pos,m3,1.,15.),max(ownInk(pos,m4,1.,17.),ownInk(pos,m5,1.,17.))));
   mask=max(mask,max(ownInk(pos,m6,1.,13.),ownInk(pos,m7,2.,18.)));
   if(meterValid<.5)mask=shoulderField;
   float f=smoothstep(.10,.98,d)*(.40+.60*mask);
   float knee=.094,span=.061;float Yc=y<knee?y:knee+span*(1.-exp(-(y-knee)/span));
   rich*=pow(clamp(Yc/max(y,.0001),.0001,1.),f);
   float3 dressed=encode(rich);
   // Only the facing shoulder borrows color from a second bent SOURCE ray. No hue strip or lining.
   float side=dot(n,dir);
   float bend=exp(-.5*pow((d-1.6)/1.10,2.))*pow(max(side,0.),1.8);
   float3 edgeSample=ray(uv+n*dp*(1.9+1.3*side),col);float diffLum=lum(edgeSample)-lum(col);
   dressed+=clamp((edgeSample-col)-float3(diffLum),float3(-.14),float3(.14))*(.36*bend);
   float spec=.23*pow(max(side,0.),3.)*exp(-.5*pow((d-.60)/.5,2.));
   dressed=mix(dressed,float3(1.),spec*(.46+.54*(1.-Y)));
   dressed*=1.-.115*pow(max(-side,0.),2.3)*exp(-.5*pow((d-.95)/.83,2.));
   return half4(half3(clamp(dressed,0.,1.))*a.a,a.a);
 }

 float l=lum(col),ch=max(max(col.r,col.g),col.b)-min(min(col.r,col.g),col.b);
 // A restrained light lift on the exposed shoulders. Hue is borrowed, not added to neutral glass.
 col=mix(float3(l),col,1.+.09+.13*profile+.035*shoulder+.052*dockPop);
 col=mix(col,float3(1.),(.034+.055*profile+.019*shoulder+.026*dockPop)*(1.-l));
 if(probeLayer>1.5)return half4(half3(clamp(col,0.,1.))*a.a,a.a);
 float3 base=linearize(clamp(col,0.,1.));float L=lum(base);
 // White ink is invariant. Compress bright source only where the mascot, goal and steps must read.
 // The chroma ratios remain intact and the perimeter stays clear. L=.153 gives >5:1 on white.
 float knee=.045,span=.084+.015*shoulder+.008*pow(clamp(unit.y*.5+.5,0.,1.),2.);
 float mapped=L<=knee?L:knee+span*(1.-exp(-(L-knee)/span));
 // Optical density interpolation, not a linear opacity layer. The taper stays gradual while
 // keeping the white lettering legible at the ends of its measured lines.
 base*=pow(clamp(mapped/max(.0001,L),.0001,1.),field);
 col=encode(base);
 float side=dot(n,dir);
 col=mix(col,float3(1.,.997,.989),(.46+.40*(1.-l))*pow(max(side,0.),1.8)*exp(-d/.66));
 col*=1.-.18*pow(max(-side,0.),2.5)*exp(-d/1.35);
 return half4(half3(clamp(col,0.,1.))*a.a,a.a);
}
"""

internal const val WATER_RECESS="""
// A concave cut into the same owned, already-diffused decorative shell. Drawn only behind the two action glyphs.
uniform shader content;uniform float2 sizePx;uniform float dp;uniform float2 light;
half4 main(float2 p){
 float2 h=sizePx/(2.*dp),z=p/dp-h;float r=h.y;float2 inAxis=float2(clamp(z.x,-h.x+r,h.x-r),0.);
 float2 v=z-inAxis;float len=length(v),d=r-len;float2 n=v/max(.001,len);
 float lip=(1.-smoothstep(0.,7.,d))*smoothstep(-.01,1.8,d);
 half4 c=content.eval(p+n*(dp*1.95*lip));float3 rgb=float3(c.rgb)/max(float(c.a),.0001);
 float lit=dot(n,normalize(light+float2(.00001)));float edge=exp(-max(0.,d)/.68);
 // Carved surface: occlusion toward the lamp, a barely lit return away from it. No independent fill or drop shadow.
 rgb*=1.-.10*max(0.,lit)*edge-.025;rgb=mix(rgb,float3(1.),.20*max(0.,-lit)*edge);
 return half4(half3(rgb)*c.a,c.a);
}
"""

// A single round, concave optical boundary. Both stroke-free shoulders borrow the actual local
// panel; the tiny shadow is opposite the same directional light as the parent. UI glyph stays sharp.
internal const val WATER_DOCK_WELL="""
uniform shader content;uniform float2 sizePx;uniform float dp;uniform float2 light;
half4 main(float2 p){
 float2 q=(p-.5*sizePx)/dp;float r=length(q),R=.5*min(sizePx.x,sizePx.y)/dp;
 float d=max(0.,R-r);float2 n=q/max(r,.01);float2 l=light;
 if(dot(l,l)<.025)l=float2(-.76,-.55);l=normalize(l);
 float side=dot(n,l),couple=exp(-.5*pow((d-2.9)/2.2,2.));
 half4 c=content.eval(p+n*(dp*2.7*couple));
 float3 rgb=float3(c.rgb)/max(float(c.a),.001),lit=max(side,0.),away=max(-side,0.);
 float shoulder=exp(-.5*pow((d-1.10)/.82,2.));
 rgb*=1.-.145*pow(away,1.3)*exp(-.5*pow((d-1.65)/1.18,2.))-.025*exp(-d/7.);
 rgb=mix(rgb,float3(1.),.43*pow(lit,1.75)*shoulder+.065*lit*exp(-d/6.));
 return half4(half3(clamp(rgb,0.,1.))*c.a,c.a);
}"""
