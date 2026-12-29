# Gson reads these persisted models by field name through reflection.
-keep class dev.jmx.client.AccountProfile { <fields>; }
-keep class dev.jmx.client.AccountCredentials { <fields>; }
-keep class dev.jmx.client.core.session.PersistentCookieStore$PersistedCookie { <fields>; }
-keep class dev.jmx.client.core.download.PersistedChapterDownloadTask { <fields>; }
-keep class dev.jmx.client.ReaderComicRecord { <fields>; }
-keep class dev.jmx.client.ReaderComicStateEnvelope { <fields>; }
-keep class dev.jmx.client.CommentHistoryEntry { <fields>; }
-keep class dev.jmx.client.AccountCommentState { <fields>; }
-keep class dev.jmx.client.CommentSafeguardEnvelope { <fields>; }
-keep class dev.jmx.client.CommentDraftEntry { <fields>; }
-keep class dev.jmx.client.CommentDraftEnvelope { <fields>; }
-keep class dev.jmx.client.StoredAccountSnapshot { <fields>; }
-keep class dev.jmx.client.MultiAccountEnvelope { <fields>; }
-keep class dev.jmx.client.FollowedArtist { <fields>; }
-keep class dev.jmx.client.FollowedArtistEnvelope { <fields>; }
-keep class dev.jmx.client.AccountTaskProgress { <fields>; }
-keep class dev.jmx.client.TaskCenterEnvelope { <fields>; }

-keepattributes Signature,*Annotation*

# The JVM download codec is retained in core for diagnostics and future download UI work.
# Android does not execute this path; R8 removes it from the current application surface.
-dontwarn java.awt.**
-dontwarn javax.imageio.**
-dontwarn com.twelvemonkeys.**
