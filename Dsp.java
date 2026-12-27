package com.mcord;

public class Dsp {
  public volatile float gainDb=0, bassDb=0, trebleDb=0, nrDb=10, ratio=2, agcTargetDb=-20;
  public volatile boolean agc=true;
  static final float FS=48000, CEIL=0.89f; // -1 dBFS
  private final Biquad hp=new Biquad(), lo=new Biquad(), hi=new Biquad();
  private float env, gate=1, agcDb, compEnv, lim=1;

  static float lin(float db){ return (float)Math.pow(10,db/20); }
  static float db(float x){ return (float)(20*Math.log10(x+1e-9f)); }
  static float coef(float ms){ return (float)Math.exp(-1/(ms*0.001f*FS)); }

  public void process(float[] b,int n){
    hp.highPass(80); lo.shelf(200,bassDb,false); hi.shelf(3500,trebleDb,true);
    float up=coef(5), down=coef(120), open=coef(3), close=coef(150), slow=coef(600), rel=coef(80);
    float g=lin(gainDb), floor=lin(-nrDb);
    for(int i=0;i<n;i++){
      float x=hp.run(b[i]);
      float a=Math.abs(x), c=a>env?up:down;
      env=c*env+(1-c)*a;
      boolean voice=db(env)>-48;
      float want=voice?1:floor, k=want>gate?open:close;
      gate=k*gate+(1-k)*want;
      // AGC adapts only on voice, so silence is never pumped up
      if(voice){ float t=agc?Math.max(-6,Math.min(18,agcTargetDb-db(env))):0; agcDb=slow*agcDb+(1-slow)*t; }
      x=hi.run(lo.run(x))*gate*g*lin(agc?agcDb:0);
      float m=Math.abs(x); c=m>compEnv?up:down;
      compEnv=c*compEnv+(1-c)*m;
      float over=db(compEnv)+18;
      if(over>0) x*=lin(-over*(1-1/ratio));
      x*=lin(18*(1-1/ratio)*0.5f); // makeup gain
      lim=1-rel*(1-lim);
      if(Math.abs(x)*lim>CEIL) lim=CEIL/Math.abs(x); // instant attack
      b[i]=x*lim;
    }
  }

  static class Biquad {
    float b0=1,b1,b2,a1,a2,x1,x2,y1,y2;
    float run(float x){ float y=b0*x+b1*x1+b2*x2-a1*y1-a2*y2; x2=x1;x1=x;y2=y1;y1=y; return y; }
    void set(double B0,double B1,double B2,double A0,double A1,double A2){
      b0=(float)(B0/A0);b1=(float)(B1/A0);b2=(float)(B2/A0);a1=(float)(A1/A0);a2=(float)(A2/A0); }
    void highPass(double f){ double w=2*Math.PI*f/FS,c=Math.cos(w),al=Math.sin(w)/1.414;
      set((1+c)/2,-(1+c),(1+c)/2,1+al,-2*c,1-al); }
    void shelf(double f,double gain,boolean high){
      double A=Math.pow(10,gain/40),w=2*Math.PI*f/FS,c=Math.cos(w),s=high?-1:1,
        r=2*Math.sqrt(A)*Math.sin(w)/1.414, p=A+1, m=A-1;
      set(A*(p-s*m*c+r), s*2*A*(m-s*p*c), A*(p-s*m*c-r),
          p+s*m*c+r, -s*2*(m+s*p*c), p+s*m*c-r); }
  }
}
