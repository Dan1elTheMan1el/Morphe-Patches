// Ported from Dutch App Patches' native Android Auto navigation (JohninNL, GPLv3), as fixed for
// Maps 26.44 in shuili1013/Maps-AA-AnyMode-Morphe and shipped in Homie-7/AA_Max (GPLv3).
package app.danielthemaniel.patches.googlemaps.extension.car;

import android.content.Context;
import android.os.Handler;
import android.util.Log;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

/** Subscribes to the same immutable native navigation snapshots as Maps' car provider. */
public final class NativeGuidance implements AutoCloseable {
    static final class Snapshot {
        final boolean guiding;
        final String cue;
        final int meters,seconds;
        /** androidx.car.app Maneuver type (0 = unknown); exit number and angle are for roundabouts. */
        int maneuver,exitNumber,exitAngle;
        /** To the next destination or stop; -1 = unknown. */
        int destinationMeters=-1,destinationSeconds=-1;
        Snapshot(boolean guiding,String cue,int meters,int seconds){this.guiding=guiding;this.cue=cue;this.meters=meters;this.seconds=seconds;}
    }
    private final Object source,listener;
    private final Class<?> marker;
    private boolean closed;

    NativeGuidance(Context context,Handler main,Consumer<Snapshot> callback,Consumer<Throwable> failure)throws Exception{
        this(acquire(),context.getClassLoader().loadClass(MapsAbi.n("blra")),context.getClassLoader().loadClass(MapsAbi.n("blrb")),
                command->main.post(command),callback,failure);
    }
    NativeGuidance(Object source,Class<?> listenerType,Class<?> marker,Executor executor,Consumer<Snapshot> callback,Consumer<Throwable> failure)throws Exception{
        this.source=source;this.marker=marker;
        listener=Proxy.newProxyInstance(listenerType.getClassLoader(),new Class<?>[]{listenerType},(proxy,method,args)->{
            if(method.getDeclaringClass()==Object.class){
                if("hashCode".equals(method.getName()))return System.identityHashCode(proxy);
                if("equals".equals(method.getName()))return proxy==args[0];
                return "Maps CAL guidance listener";
            }
            if(MapsAbi.n("blra.se").equals(method.getName())&&!closed){
                try{callback.accept(snapshot(args[0]));}catch(Exception error){failure.accept(error);}
            }
            return null;
        });
        method(source,MapsAbi.n("blrr.a"),marker,Executor.class).invoke(source,listener,executor);
        try{callback.accept(snapshot(field(source,MapsAbi.n("blrr.b"))));}
        catch(Exception error){close();throw error;}
    }
    /** Maps' guidance state holder, handed over by the patch when Maps creates it. */
    private static volatile Object current;
    public static void source(Object holder){current=holder;}
    private static Object acquire(){
        Object holder=current;
        if(holder==null)throw new IllegalStateException("Maps guidance is not running yet");
        return holder;
    }
    static Snapshot snapshot(Object value)throws Exception{
        Object mode=field(value,MapsAbi.n("blqy.c"));
        if(!(mode instanceof Enum))throw new IllegalStateException("Maps native guidance mode changed");
        boolean guiding="GUIDING".equals(((Enum<?>)mode).name());
        if(!guiding)return new Snapshot(false,null,0,0);
        Object route=field(value,MapsAbi.n("blqy.b"));
        Object model=route==null?null:field(route,MapsAbi.n("blrn.a"));
        if(model==null)return new Snapshot(true,null,0,0);
        Object progress=method(model,MapsAbi.n("bmgp.e")).invoke(model);
        Object step=field(progress,MapsAbi.n("blvb.d"));
        Object cue=step==null?null:field(step,MapsAbi.n("ycx.q"));
        if(cue!=null&&!(cue instanceof CharSequence))throw new IllegalStateException("Maps instruction text ABI changed");
        Snapshot snapshot=new Snapshot(true,cue==null?null:cue.toString(),((Number)field(progress,MapsAbi.n("blvb.i"))).intValue(),((Number)field(progress,MapsAbi.n("blvb.j"))).intValue());
        // Extras for the car's cluster/HUD: without them the instruction and distance still go out.
        try{if(step!=null)maneuver(snapshot,step);}
        catch(Exception error){Log.w("MapsNativeCar","Turn type unavailable",error);}
        try{
            snapshot.destinationMeters=((Number)field(progress,MapsAbi.n("blvb.n"))).intValue();
            snapshot.destinationSeconds=((Number)method(progress,MapsAbi.n("blvb.d")).invoke(progress)).intValue();
        }catch(Exception error){
            snapshot.destinationMeters=snapshot.destinationSeconds=-1;
            Log.w("MapsNativeCar","Destination estimate unavailable",error);
        }
        return snapshot;
    }
    private static void maneuver(Snapshot snapshot,Object step)throws Exception{
        String type=name(field(step,MapsAbi.n("ycx.c"))),side=name(field(step,MapsAbi.n("ycx.d"))),
                turn=name(field(step,MapsAbi.n("ycx.e"))),driving=name(field(step,MapsAbi.n("ycx.I")));
        int angle=((Number)field(step,MapsAbi.n("ycx.f"))).intValue(),exit=((Number)field(step,MapsAbi.n("ycx.g"))).intValue();
        int code=maneuverType(type,turn,side,driving);
        if(code>=32&&code<=35){
            // Maps' own fallback when the route has no angle: by how sharp the turn is.
            boolean across="LEFT".equals(driving)?"SIDE_RIGHT".equals(side):"SIDE_LEFT".equals(side);
            if(angle<0)switch(turn){
                case "TURN_SLIGHT":angle=across?225:135;break;
                case "TURN_NORMAL":angle=across?270:90;break;
                case "TURN_SHARP":angle=across?315:45;break;
                case "TURN_UTURN":angle=360;break;
                case "TURN_STRAIGHT":angle=180;break;
            }
            boolean clockwise=code<=33;
            // The car library requires an exit number, and an angle of 1-360 for the types that have one.
            if(exit<1)code=clockwise?43:45;
            else if(angle<1||angle>360)code=clockwise?32:34;
        }
        snapshot.maneuver=code;snapshot.exitNumber=exit;snapshot.exitAngle=angle;
    }
    /**
     * Maps' turn (type, sharpness, side, driving side) as an androidx.car.app Maneuver type; 0 = unknown.
     * The same table Maps uses for the stock Android Auto app (trw in 26.44, tsc in 26.47).
     */
    static int maneuverType(String type,String turn,String side,String driving){
        int right="SIDE_RIGHT".equals(side)?1:0;
        boolean sided=right==1||"SIDE_LEFT".equals(side);
        int roundabout="LEFT".equals(driving)?0:"RIGHT".equals(driving)?2:-1; // clockwise, counterclockwise
        switch(type){
            case "DEPART":return 1;
            case "NAME_CHANGE":return 2;
            case "STRAIGHT":return 36;
            case "UTURN":return sided?11+right:0;
            case "FORK":return sided?25+right:0;
            case "MERGE":return sided?27+right:29;
            case "FERRY":return sided?47+right:37;
            case "FERRY_TRAIN":return sided?49+right:38;
            case "DESTINATION":return sided?41+right:39;
            case "ROUNDABOUT_ENTER":return roundabout<0?0:43+roundabout;
            case "ROUNDABOUT_EXIT":return roundabout<0?0:44+roundabout;
            case "ROUNDABOUT_ENTER_AND_EXIT":return roundabout<0?0:32+roundabout+("TURN_UNKNOWN".equals(turn)?0:1);
            case "TURN":case "ON_RAMP":case "OFF_RAMP":break;
            default:return 0;
        }
        if("TURN_STRAIGHT".equals(turn))return 36;
        if(!sided)return 0;
        boolean on="ON_RAMP".equals(type),off="OFF_RAMP".equals(type);
        switch(turn){
            case "TURN_SLIGHT":return (on?13:off?21:5)+right;
            case "TURN_NORMAL":return (on?15:off?23:7)+right;
            case "TURN_SHARP":return (on?17:9)+right;
            case "TURN_KEEP":return 3+right;
            case "TURN_UTURN":return (on?19:11)+right;
            default:return 0;
        }
    }
    private static String name(Object value){return value instanceof Enum?((Enum<?>)value).name():"";}
    @Override public void close()throws Exception{
        if(closed)return;closed=true;method(source,MapsAbi.n("blrr.c"),marker).invoke(source,listener);
    }
    private static Object field(Object value,String name)throws Exception{Field field=value.getClass().getField(name);field.setAccessible(true);return field.get(value);}
    private static Method method(Object value,String name,Class<?>...parameters)throws Exception{Method method=value.getClass().getMethod(name,parameters);method.setAccessible(true);return method;}
}
