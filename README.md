# Miran's YT — Android 4.4+ Native 1080p YouTube Player

Android 4.4 (KitKat / API 19) এবং তার পরের সব Android TV / মোবাইল ডিভাইসের জন্য তৈরি নেটিভ YouTube অ্যাপ, যেখানে **অ্যাপের নিজস্ব বিল্ট-ইন ExoPlayer**-এ **1080p** পর্যন্ত বিজ্ঞাপনছাড়া ভিডিও চলে এবং ইন-অ্যাপ অনলাইন আপডেট সিস্টেম যুক্ত আছে।

## অনলাইন ইন-অ্যাপ আপডেট কীভাবে কাজ করে (GitHub Releases: `doloncj193-bit/mirans-yt-tv`)
1. অ্যাপটি চালু হলে ও **🔄 Update** বাটনে ক্লিক করলে `https://github.com/doloncj193-bit/mirans-yt-tv/releases/latest/download/version.json` থেকে নতুন ভার্সন চেক করে।
2. ভবিষ্যতে কোনো পরিবর্তন করলে [app/build.gradle.kts](app/build.gradle.kts)-এ `versionCode` ১ ধাপ বাড়ান ও `versionName` আপডেট করুন, নতুন `app-release.apk` বিল্ড করুন এবং [version.json](version.json) আপডেট করে নতুন GitHub Release পাবলিশ করুন।
3. এরপর থেকেই ফোন ও টিভিতে **🔄 Update** চাপলেই নতুন ভার্সন ডাউনলোড ও ইনস্টল হবে।

> **সতর্কতা (Signing Key):** আগের ও নতুন `.apk` একই পিসি (একই keystore) দিয়ে বিল্ড করলে সরাসরি আপডেট হবে।
