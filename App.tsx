import { StatusBar } from 'expo-status-bar';
import { StyleSheet, Text, View } from 'react-native';

// reified-bug is autolinked as a native module. Its ModuleDefinition (and the
// crash we're chasing, if it reproduces) runs during native module
// registration at app start, regardless of any JS import/usage below.

export default function App() {
  return (
    <View style={styles.container}>
      <Text>If you see this, the app did not crash.</Text>
      <StatusBar style="auto" />
    </View>
  );
}

const styles = StyleSheet.create({
  container: {
    flex: 1,
    backgroundColor: '#fff',
    alignItems: 'center',
    justifyContent: 'center',
  },
});
