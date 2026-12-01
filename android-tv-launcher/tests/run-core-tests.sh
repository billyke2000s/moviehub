#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
mkdir -p build/core-tests
javac -d build/core-tests android-tv-launcher/app/src/main/java/local/tv/home/{Playlist,Network,EpisodeOrder,ChannelQuery,EpgMatch,EpgLookup,SkyNumbers,GuideOrder,SkipQueue,ErrorLog,SpeedTest,ChannelIdentity,ChannelCategory,LiveProgress,LiveBuffering,LiveRestartBudget,ColourPress,VideoDetails,LiveStallRules,ContinueWatching,SubtitleStyle,TitleRatings,PlaybackEnd,CatalogueCache,TrackNames,PhoneEntry,HelpChecks,PlainWords,PhoneScale,UpdateFeeds,ServerJson,ServerClient}.java android-tv-launcher/tests/{PlaylistTest,NetworkTest,ChannelQueryTest,EpgMatchTest,EpgLookupTest,SkyNumbersTest,GuideOrderTest,SkipQueueTest,TroubleshootingTest,ChannelIdentityTest,LiveProgressTest,LiveBufferingTest,LiveRestartBudgetTest,ColourPressTest,VideoDetailsTest,LiveStallRulesTest,ContinueWatchingTest,SubtitleStyleTest,TitleRatingsTest,PlaybackEndTest,CatalogueCacheTest,TrackNamesTest,PhoneEntryTest,MenuWordsTest,PhoneScaleTest,MockMovieHubServer,ServerClientTest}.java
for test in PlaylistTest NetworkTest ChannelQueryTest EpgMatchTest EpgLookupTest SkyNumbersTest GuideOrderTest SkipQueueTest TroubleshootingTest ChannelIdentityTest LiveProgressTest LiveBufferingTest LiveRestartBudgetTest ColourPressTest VideoDetailsTest LiveStallRulesTest ContinueWatchingTest SubtitleStyleTest TitleRatingsTest PlaybackEndTest CatalogueCacheTest TrackNamesTest PhoneEntryTest MenuWordsTest PhoneScaleTest ServerClientTest; do
    java -Xmx64m -cp build/core-tests local.tv.home.$test
done
