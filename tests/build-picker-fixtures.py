from pathlib import Path
import subprocess
from shutil import copyfile

project = Path(__file__).resolve().parent.parent
base = project / 'build' / 'picker-fixtures'
def run(*params):
    subprocess.run(list(map(str,params)),check=True,timeout=180)

for package, app, cases in [
        ("dev.getpage.qa", "Daybook", [
            ("Compact","오늘 일정","일정 요약",2,2,"#31565D","오늘     12\n오후 3:00   미팅"),
            ("Wide","오늘 일정","가로 일정",4,2,"#453789","12월 12일\n14:00   회의    ·    18:00   저녁"),
            ("Ring","오늘 일정","다가오는 일정",2,2,"#88405B","다음 일정\n오후 2:00   회의"),
            ("Hidden","오늘 일정","숨김",1,1,"#774410","hidden")]),
        ("dev.getpage.other", "Plan", [("Alt","오늘 일정","타사 일정",2,2,"#68334D","오늘\n2개의 약속")])]:
    target=base/package
    java=target/"dashboard"/"src"
    xml=target/"dashboard"/"res"/"xml"
    res=xml.parent
    for d in [java,xml,res/"values",res/"layout"]: d.mkdir(parents=True,exist_ok=True)
    copyfile(project/'build.ps1',target/'build.ps1')
    manifest=f'<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="{package}" android:versionCode="1" android:versionName="1"><application android:label="{app}">'
    manifest+='<activity android:name=".Main" android:exported="true"><intent-filter><action android:name="android.intent.action.MAIN"/><category android:name="android.intent.category.LAUNCHER"/></intent-filter></activity>'
    (java/'Main.java').write_text(f'package {package}; public final class Main extends android.app.Activity {{ public void onCreate(android.os.Bundle b){{super.onCreate(b);finish();}} }}',encoding='utf-8')
    values="<resources>"
    for cls,name,desc,w,h,bg,display in cases:
        token=cls.lower()
        values+=f'<string name="{token}">{desc}</string>'
        hide='android:widgetFeatures="hide_from_picker"' if cls=="Hidden" else ''
        manifest+=f'<receiver android:name=".{cls}" android:label="{name}" android:exported="false"><intent-filter><action android:name="android.appwidget.action.APPWIDGET_UPDATE"/></intent-filter><meta-data android:name="android.appwidget.provider" android:resource="@xml/{token}" /></receiver>'
        (xml/f'{token}.xml').write_text(f'<appwidget-provider xmlns:android="http://schemas.android.com/apk/res/android" android:initialLayout="@layout/{token}" android:previewLayout="@layout/{token}" android:description="@string/{token}" android:minWidth="{w*60}dp" android:minHeight="{h*60}dp" android:targetCellWidth="{w}" android:targetCellHeight="{h}" android:widgetCategory="home_screen" {hide}/>',encoding='utf-8')
        (res/'layout'/f'{token}.xml').write_text(f'<TextView xmlns:android="http://schemas.android.com/apk/res/android" android:layout_width="match_parent" android:layout_height="match_parent" android:textColor="#ffffff" android:textSize="17sp" android:text="{display}" android:gravity="center" android:background="{bg}"/>',encoding='utf-8')
        (java/f'{cls}.java').write_text(f'''package {package};
import android.appwidget.*;
import android.content.Context;
import android.widget.RemoteViews;
public final class {cls} extends AppWidgetProvider {{
  @Override public void onUpdate(Context context, AppWidgetManager manager, int[] ids){{
    manager.updateAppWidget(ids,new RemoteViews(context.getPackageName(),R.layout.{token}));
  }}
}}
''',encoding='utf-8')
    (target/'dashboard'/'AndroidManifest.xml').write_text(manifest+'</application></manifest>',encoding='utf-8')
    (res/'values'/'names.xml').write_text(values+'</resources>',encoding='utf-8')
    run("pwsh","-NoProfile","-File",target/'build.ps1','-OutputApk',base/(app+'.apk'))
