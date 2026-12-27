package app.aster.vpn;

import android.app.job.*;
import android.content.*;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import android.os.*;

/** Android chooses the execution time; due subscriptions are also checked on app open. */
public final class SubscriptionUpdater extends JobService {
    static final int JOB_ID=41001;
    private static final Object PLAN=new Object();private static Work active;
    private static final Handler main=new Handler(Looper.getMainLooper());private static Context scheduleContext;
    private static final Runnable reschedule=()->schedule(scheduleContext);
    private static final class Work {final AtomicBoolean cancelled=new AtomicBoolean();final ExecutorService worker=ResourceExecutors.fixed(1,"subscription-job");}
    private Work work;
    static void requestSchedule(Context context){scheduleContext=context.getApplicationContext();main.removeCallbacks(reschedule);main.postDelayed(reschedule,100);}
    static void schedule(Context context){
        if(SettingsReset.inProgress||IdleShutdown.suspended(context))return;
        JobScheduler jobs=context.getSystemService(JobScheduler.class);
        if(jobs==null)return;
        long next=-1;
        try{
            if(StoreConsent.allowed(context)&&AppSettings.load(context).backgroundUpdates)
                next=nextAt(new ProfileStore(context).loadState(),System.currentTimeMillis());
        }catch(Exception unreadable){return;}
        synchronized(PLAN){
            if(active!=null)return;
            if(next<0){jobs.cancel(JOB_ID);return;}
            JobInfo pending=jobs.getPendingJob(JOB_ID);
            if(pending!=null&&!pending.isPeriodic()&&pending.getExtras().getBoolean("anyNetwork")
                    &&pending.getExtras().getLong("nextAt",-1)==next)return;
            PersistableBundle extras=new PersistableBundle();
            extras.putLong("nextAt",next);
            extras.putBoolean("anyNetwork",true);
            long delay=Math.max(canAutoRefresh(context)?1000:60000,next-System.currentTimeMillis());
            jobs.schedule(new JobInfo.Builder(JOB_ID,new ComponentName(context,SubscriptionUpdater.class))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setMinimumLatency(delay)
                    .setExtras(extras).setPersisted(true).build());
        }
    }
    static boolean canAutoRefresh(Context context){
        return StoreConsent.allowed(context)&&canAutoRefresh(activeNetwork(context),TunnelService.busy);
    }
    static NetworkCapabilities activeNetwork(Context context){
        ConnectivityManager manager=context.getSystemService(ConnectivityManager.class);
        Network active=manager==null?null:manager.getActiveNetwork();
        return active==null?null:manager.getNetworkCapabilities(active);
    }
    static boolean canAutoRefresh(NetworkCapabilities network,boolean connecting){
        return !connecting&&network!=null
                &&network.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                &&!network.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL)
                &&(network.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                    ||network.hasTransport(NetworkCapabilities.TRANSPORT_VPN));
    }
    static boolean wifi(NetworkCapabilities network){
        return network!=null&&network.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                &&!network.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR);
    }
    static boolean dueOnOpen(Subscription sub,long now,boolean wifiEntry){
        if(!wifiEntry||sub.refreshDenied)return sub.due(now);
        return sub.refreshHours>0&&(sub.lastAttempt<=0||now<sub.lastAttempt||now-sub.lastAttempt>=60000L);
    }
    static long nextAt(ProfileStore.State state,long now){
        long next=Long.MAX_VALUE;
        for(Subscription sub:state.subscriptions){
            if(SubscriptionRefresh.running(sub.id))continue;
            next=Math.min(next,sub.nextRefreshAt(now));
        }
        return next==Long.MAX_VALUE?-1:next;
    }
    static int syncDue(Context context,long now,AtomicBoolean cancelled)throws Exception{
        AppSettings settings=AppSettings.load(context);
        if(!settings.backgroundUpdates||cancelled.get()||!canAutoRefresh(context))return 0;
        int count=0;
        ProfileStore.State state=new ProfileStore(context).loadState();
        for(Subscription sub:state.subscriptions){
            if(cancelled.get()||!canAutoRefresh(context))break;
            if(!sub.due(now)||SubscriptionRefresh.running(sub.id))continue;
            try{
                if(SubscriptionRefresh.start(context,sub).get().success&&!cancelled.get())count++;
            }catch(InterruptedException stopped){Thread.currentThread().interrupt();break;}
        }
        return count;
    }

    @Override public boolean onStartJob(JobParameters params){if(IdleShutdown.suspended(this))return false;Work execution=new Work();work=execution;synchronized(PLAN){active=execution;}execution.worker.execute(()->{try{syncDue(this,System.currentTimeMillis(),execution.cancelled);}catch(Exception ignored){}finally{main.post(()->{if(!execution.cancelled.get())jobFinished(params,false);synchronized(PLAN){if(active==execution)active=null;}requestSchedule(this);});execution.worker.shutdown();}});return true;}
    @Override public boolean onStopJob(JobParameters params){Work execution=work;if(execution!=null){execution.cancelled.set(true);execution.worker.shutdownNow();synchronized(PLAN){if(active==execution)active=null;}}requestSchedule(this);return false;}
}
