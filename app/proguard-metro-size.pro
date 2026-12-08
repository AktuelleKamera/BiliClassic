# XML inflates TurnLayout by its full name; fragment state uses class names.
# Keep the entry points rather than every member of the Metro package.
-keep class tv.biliclassic.metro.TurnLayout {
    public <init>(android.content.Context, android.util.AttributeSet);
}
-keep class tv.biliclassic.metro.** extends android.support.v4.app.Fragment {
    public <init>();
}
-keep class tv.biliclassic.metro.** extends android.app.Fragment {
    public <init>();
}
