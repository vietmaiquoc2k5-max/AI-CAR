package com.aidrive.traffic71;

import android.app.Activity;
import android.os.Bundle;
import android.database.Cursor;
import org.sqlite.database.sqlite.SQLiteDatabase;
import android.widget.TextView;
import android.util.Log;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.InflaterInputStream;

/** Separate replay harness. No GPS capture, camera, model, network or alerts. */
public class MainActivity extends Activity {
    private TextView status;
    private File folder;

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        status = new TextView(this);
        status.setTextSize(18);
        status.setPadding(28, 28, 28, 28);
        setContentView(status);
        folder = getExternalFilesDir(null);
        if (!new File(folder, "traffic.sqlite").exists()) {
            status.setText("Traffic 7.1 research\nWaiting for experiment database.\nNo driving alerts.");
            return;
        }
        status.setText("Traffic 7.1: running real OSM geometry replay...\nNo driving alerts.");
        new Thread(this::benchmark, "traffic71-replay").start();
    }

    private static byte[] read(InputStream input) throws IOException {
        try (InputStream src = input; ByteArrayOutputStream dst = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192]; int n;
            while ((n = src.read(buffer)) >= 0) dst.write(buffer, 0, n);
            return dst.toByteArray();
        }
    }

    private static double heading(double x1, double y1, double x2, double y2) {
        return (Math.toDegrees(Math.atan2((x2-x1)*Math.cos(Math.toRadians((y1+y2)/2)), y2-y1))+360)%360;
    }
    private static double delta(double a, double b) { return Math.abs(((a-b+540)%360)-180); }

    private ArrayList<Long> nearby(SQLiteDatabase db, double x, double y, double radius, String table) {
        double dy = radius/111320, dx = dy/Math.cos(Math.toRadians(y));
        String[] args = {Double.toString(x+dx), Double.toString(x-dx), Double.toString(y+dy), Double.toString(y-dy)};
        ArrayList<Long> ids = new ArrayList<>();
        try (Cursor c = db.rawQuery("SELECT id FROM "+table+"_index WHERE min_lon<=? AND max_lon>=? AND min_lat<=? AND max_lat>=?", args)) {
            while (c.moveToNext()) ids.add(c.getLong(0));
        }
        return ids;
    }

    private JSONObject match(SQLiteDatabase db, double x, double y, double course) throws Exception {
        long bestId = -1; double bestScore = Double.POSITIVE_INFINITY; int close = 0;
        double scale = Math.cos(Math.toRadians(y));
        ArrayList<Long> accepted = new ArrayList<>(); boolean bestConditional = false;
        for (long id : nearby(db, x, y, 50, "road")) {
            byte[] blob, rules; String oneway;
            try (Cursor c = db.rawQuery("SELECT geom,oneway,rules FROM roads WHERE id=?", new String[]{Long.toString(id)})) {
                if (!c.moveToFirst()) continue;
                blob=c.getBlob(0); oneway=c.isNull(1)?null:c.getString(1); rules=c.getBlob(2);
            }
            JSONObject tags = new JSONObject(new String(read(new InflaterInputStream(new ByteArrayInputStream(rules))), StandardCharsets.UTF_8));
            ByteBuffer raw = ByteBuffer.wrap(read(new InflaterInputStream(new ByteArrayInputStream(blob)))).order(ByteOrder.LITTLE_ENDIAN);
            int n=raw.getInt();
            if (raw.remaining()!=n*16 || n<2) throw new IOException("Invalid lossless geometry payload");
            double px=raw.getDouble(), py=raw.getDouble();
            double nearest=Double.POSITIVE_INFINITY, bearing=0;
            for (int i=1;i<n;i++) {
                double qx=raw.getDouble(), qy=raw.getDouble();
                double ax=(px-x)*111320*scale, ay=(py-y)*111320;
                double bx=(qx-x)*111320*scale, by=(qy-y)*111320;
                double dx=bx-ax,dy=by-ay,denom=dx*dx+dy*dy;
                if (denom>0) {
                    double t=Math.max(0,Math.min(1,-(ax*dx+ay*dy)/denom));
                    double distance=Math.hypot(ax+t*dx,ay+t*dy);
                    if(distance<nearest) { nearest=distance; bearing=heading(px,py,qx,qy); }
                }
                px=qx;py=qy;
            }
            if(nearest>50) continue;
            boolean conditional=tags.has("oneway:conditional") || "reversible".equals(oneway) || "alternating".equals(oneway);
            boolean forward="yes".equals(oneway)||"1".equals(oneway)||"true".equals(oneway)||(oneway==null&&"roundabout".equals(tags.optString("junction")));
            double error;
            if(!conditional&&"-1".equals(oneway)) error=delta(course,(bearing+180)%360);
            else if(!conditional&&forward) error=delta(course,bearing);
            else error=Math.min(delta(course,bearing),delta(course,(bearing+180)%360));
            if(error>45) continue;
            accepted.add(id);if(nearest<8) close++;
            double score=nearest+.2*error;
            if(score<bestScore || (score==bestScore&&id<bestId)) {bestScore=score;bestId=id;bestConditional=conditional;}
        }
        return new JSONObject().put("top1",bestId).put("candidate_ids",new JSONArray(accepted)).put("ambiguous",close>1).put("usable_for_replay",bestId!=-1&&close<=1&&!bestConditional).put("warning_eligible",false);
    }

    private static JSONObject timing(ArrayList<Double> times) throws Exception {
        Collections.sort(times); int n=times.size();
        return new JSONObject().put("queries",n).put("p50_ms",times.get((n-1)/2)).put("p95_ms",times.get((int)(.95*(n-1)))).put("p99_ms",times.get((int)(.99*(n-1)))).put("max_ms",times.get(n-1));
    }

    private void benchmark() {
        JSONObject report = new JSONObject();
        try {
            System.loadLibrary("sqliteX");
            File file = new File(folder,"traffic.sqlite");
            SQLiteDatabase db=SQLiteDatabase.openDatabase(file.getAbsolutePath(),null,SQLiteDatabase.OPEN_READONLY|SQLiteDatabase.NO_LOCALIZED_COLLATORS);
            try(Cursor c=db.rawQuery("SELECT sqlite_version(),sqlite_compileoption_used('ENABLE_RTREE')",null)) {
                c.moveToFirst();report.put("sqlite_version",c.getString(0)).put("rtree_compile_option",c.getInt(1)).put("sqlite_engine","official_bundled_android_bindings");
                if(c.getInt(1)!=1) throw new IOException("Bundled engine lacks RTree");
            }
            JSONArray points=new JSONArray(new String(read(getAssets().open("points.json")),StandardCharsets.UTF_8));
            ArrayList<Double> bbox=new ArrayList<>(), matching=new ArrayList<>(); JSONArray cases=new JSONArray();
            String integrity;
            try(Cursor c=db.rawQuery("PRAGMA integrity_check",null)){c.moveToFirst();integrity=c.getString(0);}
            if (!"ok".equals(integrity)) throw new IOException("Database integrity check failed");
            for(int repeat=0;repeat<3;repeat++) for(int i=0;i<points.length();i++) {
                JSONObject p=points.getJSONObject(i);double x=p.getDouble("lon"),y=p.getDouble("lat"),h=p.getDouble("course");
                long start=System.nanoTime();nearby(db,x,y,200,"feature");bbox.add((System.nanoTime()-start)/1e6);
                start=System.nanoTime();JSONObject result=match(db,x,y,h);matching.add((System.nanoTime()-start)/1e6);
                if(repeat==0) cases.put(result.put("road_id",p.getLong("road_id")).put("category",p.getString("category")));
            }
            db.close();report.put("status","completed").put("integrity",integrity).put("rtree_loaded",true).put("database_bytes",file.length()).put("bbox_200m",timing(bbox)).put("map_match_50m",timing(matching)).put("cases",cases).put("field_validation",false).put("alerts_enabled",false).put("abi",android.os.Build.SUPPORTED_ABIS[0]).put("api",android.os.Build.VERSION.SDK_INT);
        } catch(Throwable e) {
            try { report.put("status","error").put("error",e.toString()); } catch(Exception ignored) { }
            Log.e("Traffic71","Experiment error",e);
        }
        try(FileOutputStream stream=new FileOutputStream(new File(folder,"report.json"))) { stream.write(report.toString(2).getBytes(StandardCharsets.UTF_8)); } catch(Exception e) { Log.e("Traffic71","Save report",e); }
        final String text=report.optString("status")+"\nRTree: "+report.optBoolean("rtree_loaded")+"\n"+report.optJSONObject("map_match_50m")+"\nNo driving alerts. Geometry replay, not field GPS.";
        runOnUiThread(()->status.setText("Traffic 7.1 research\n"+text));
        Log.i("Traffic71",text);
    }
}
