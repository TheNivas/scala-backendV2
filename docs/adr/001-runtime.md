# Align framework patch levels
The published play-slick_2.13 5.4.0 POM depends on Play 2.9.7, Slick 3.6.0 and Scala 2.13.16. Even Play 2.9.6 requests akka-actor 2.6.21. Align to 2.9.7 and 2.6.21 to avoid mixed runtime components and forced downgrades. Keep Akka 2.6 support, licensing and dependency security review open before release.
