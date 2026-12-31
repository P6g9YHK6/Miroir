# Miroir Light only: AppInfo.light is always true there, so what only other builds reach (HTTPS
# certificates) goes
-assumevalues class com.miroir.core.AppInfo { boolean light return true; }
